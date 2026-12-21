/**
 *   Copyright 2026 Christian Trimble
 *
 *    Licensed under the Apache License, Version 2.0 (the "License");
 *    you may not use this file except in compliance with the License.
 *    You may obtain a copy of the License at
 *
 *        http://www.apache.org/licenses/LICENSE-2.0
 *
 *    Unless required by applicable law or agreed to in writing, software
 *    distributed under the License is distributed on an "AS IS" BASIS,
 *    WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *    See the License for the specific language governing permissions and
 *    limitations under the License.
 */
package com.xiantrimble.chlorine.rewrite;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.ConstantDynamic;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.objectweb.asm.tree.analysis.Frame;
import org.objectweb.asm.tree.analysis.SourceInterpreter;
import org.objectweb.asm.tree.analysis.SourceValue;

import com.xiantrimble.chlorine.rewrite.RuleSet.Kind;
import com.xiantrimble.chlorine.rewrite.RuleSet.Redirect;

/**
 * Applies a {@link RuleSet} to class files.
 *
 * <p>Calls are matched by name and descriptor, then by owner. A call whose owner is the
 * redirected member's own class is rewritten directly. A call through a subclass or
 * subinterface is resolved by reading class files; when a class on the way can't be found,
 * the call becomes an {@code invokedynamic} that makes the same decision when it is first
 * linked. Method handle constants (method references, lambdas, {@code ldc} of a handle,
 * bootstrap arguments) are rewritten the same way.</p>
 *
 * <p>The rewriter fails closed. When a matching call can't be rewritten safely, such as a
 * redirected constructor called through {@code super(...)}, it throws {@link RewriteException}
 * instead of leaving the call in place.</p>
 */
public final class ClassRewriter {

  static final String DISPATCH_OWNER = "com/xiantrimble/chlorine/runtime/Dispatch";
  static final String DISPATCH_NAME = "bootstrap";
  static final String DISPATCH_DESCRIPTOR =
      "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;"
          + "ILjava/lang/Class;Ljava/lang/String;ILjava/lang/invoke/MethodHandle;)Ljava/lang/invoke/CallSite;";
  static final Handle DISPATCH = new Handle(Opcodes.H_INVOKESTATIC, DISPATCH_OWNER, DISPATCH_NAME, DISPATCH_DESCRIPTOR, false);
  static final int DISPATCH_PLAIN = 0;
  static final int DISPATCH_CALLER_LOOKUP = 1;
  static final int DISPATCH_DENY = 2;

  static final String DENIED_OWNER = "com/xiantrimble/chlorine/runtime/Denied";
  static final String DENIED_DESCRIPTOR = "(Ljava/lang/String;)Ljava/lang/SecurityException;";
  static final Handle DENIED = new Handle(Opcodes.H_INVOKESTATIC, DENIED_OWNER, "denied", DENIED_DESCRIPTOR, false);

  private final RuleSet rules;
  private final Hierarchy hierarchy;

  public ClassRewriter(RuleSet rules, ClassFileLocator locator) {
    this(rules, new Hierarchy(locator));
  }

  private ClassRewriter(RuleSet rules, Hierarchy hierarchy) {
    this.rules = rules;
    this.hierarchy = hierarchy;
  }

  public RuleSet rules() {
    return rules;
  }

  /**
   * @return the rewritten class file, or {@code classFile} itself when no rule applies.
   * @throws RewriteException when a call matches a rule but can't be rewritten safely.
   */
  public byte[] rewrite(byte[] classFile) {
    if (rules.isEmpty()) return classFile;
    ClassReader reader = new ClassReader(classFile);
    // The class itself may be defined from bytes the locator can't find, so let the
    // hierarchy see it directly.
    return new ClassRewriter(rules, hierarchy.including(reader.getClassName(), classFile)).rewrite(reader, classFile);
  }

  private byte[] rewrite(ClassReader reader, byte[] classFile) {
    checkForbidden(reader, classFile);
    ClassNode node = new ClassNode(Opcodes.ASM9);
    reader.accept(node, 0);

    boolean changed = false;
    boolean needsFrames = false;
    String originalSuper = node.superName;
    String rebasedSuper = originalSuper == null ? null : rules.rebaseTarget(originalSuper);
    if (rebasedSuper != null) {
      node.superName = rebasedSuper;
      changed = true;
      needsFrames = true;
    }
    for (MethodNode method : node.methods) {
      MethodRewrite rewrite = new MethodRewrite(node, method, originalSuper, rebasedSuper);
      rewrite.run();
      changed |= rewrite.changed;
      needsFrames |= rewrite.stackChanged;
    }
    if (!rules.visitors().isEmpty()) {
      changed = true;
      needsFrames |= rules.visitorsNeedFrames();
    }
    if (!changed) return classFile;

    int flags = 0;
    if (needsFrames) {
      flags = (node.version & 0xFFFF) >= Opcodes.V1_6 ? ClassWriter.COMPUTE_FRAMES : ClassWriter.COMPUTE_MAXS;
    }
    ClassWriter writer = new ClassWriter(flags) {
      @Override
      protected String getCommonSuperClass(String type1, String type2) {
        return hierarchy.commonSuperClass(type1, type2);
      }
    };
    ClassVisitor chain = writer;
    List<RuleSet.ClassVisitorFactory> visitors = rules.visitors();
    for (int i = visitors.size() - 1; i >= 0; i--) {
      chain = visitors.get(i).wrap(node.name.replace('/', '.'), chain);
    }
    node.accept(chain);
    return writer.toByteArray();
  }

  /**
   * Rejects a class whose constant pool mentions a forbidden package. Every class, field, method, descriptor and
   * signature reference passes through the constant pool as UTF-8 text, so scanning it catches them all.
   */
  private void checkForbidden(ClassReader reader, byte[] classFile) {
    List<String> prefixes = rules.forbiddenPrefixes();
    if (prefixes.isEmpty()) return;
    byte[] bytes = classFile;
    for (int i = 1; i < reader.getItemCount(); i++) {
      int offset = reader.getItem(i);
      if (offset == 0 || bytes[offset - 1] != 1) continue; // not a CONSTANT_Utf8
      int length = reader.readUnsignedShort(offset);
      String text;
      try {
        text = new java.io.DataInputStream(new java.io.ByteArrayInputStream(bytes, offset, length + 2)).readUTF();
      } catch (java.io.IOException e) {
        throw new RewriteException("bad constant pool entry in " + reader.getClassName());
      }
      for (String prefix : prefixes) {
        if (text.contains(prefix)) {
          throw new RewriteException(reader.getClassName().replace('/', '.') + " refers to "
              + prefix.replace('/', '.') + "*, which is off limits");
        }
      }
    }
  }

  /** How a call or handle that matches a rule by name and descriptor is handled. */
  private static final class Match {
    final Redirect redirect;
    final boolean dynamic;

    Match(Redirect redirect, boolean dynamic) {
      this.redirect = redirect;
      this.dynamic = dynamic;
    }
  }

  private Match match(String owner, String name, String descriptor, Kind kind, String where) {
    List<Redirect> candidates = new ArrayList<>();
    for (Redirect redirect : rules.candidates(name, descriptor)) {
      if (redirect.kind != kind) continue;
      if (redirect.from.owner().equals(owner)) return new Match(redirect, false);
      candidates.add(redirect);
    }
    if (candidates.isEmpty() || kind == Kind.CONSTRUCTOR) return null;
    String declaring = hierarchy.declaringClass(owner, name, descriptor);
    if (Hierarchy.UNKNOWN.equals(declaring)) {
      if (candidates.size() > 1) {
        throw new RewriteException(where + ": can't tell which rule applies to " + owner + "." + name + descriptor
            + " because part of its class hierarchy can't be found");
      }
      return new Match(candidates.get(0), true);
    }
    for (Redirect redirect : candidates) {
      if (redirect.from.owner().equals(declaring)) return new Match(redirect, false);
    }
    return null;
  }

  private static Handle target(Redirect redirect) {
    MethodRef to = redirect.to;
    if (to == null) return DENIED;
    return new Handle(Opcodes.H_INVOKESTATIC, to.owner(), to.name(), to.descriptor(), to.ownerInterface());
  }

  private static MethodInsnNode lookupCall() {
    return new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/invoke/MethodHandles", "lookup",
        "()" + RuleSet.LOOKUP_DESCRIPTOR, false);
  }

  private static MethodInsnNode targetCall(MethodRef to) {
    return new MethodInsnNode(Opcodes.INVOKESTATIC, to.owner(), to.name(), to.descriptor(), to.ownerInterface());
  }

  private static String withLookup(String descriptor) {
    return descriptor.substring(0, descriptor.indexOf(')')) + RuleSet.LOOKUP_DESCRIPTOR + descriptor.substring(descriptor.indexOf(')'));
  }

  private Handle remap(Handle handle, String where) {
    Kind kind;
    switch (handle.getTag()) {
      case Opcodes.H_INVOKESTATIC:
        kind = Kind.STATIC;
        break;
      case Opcodes.H_INVOKEVIRTUAL:
      case Opcodes.H_INVOKEINTERFACE:
      case Opcodes.H_INVOKESPECIAL:
        kind = Kind.INSTANCE;
        break;
      case Opcodes.H_NEWINVOKESPECIAL:
        kind = Kind.CONSTRUCTOR;
        break;
      default:
        return handle;
    }
    Match match = match(handle.getOwner(), handle.getName(), handle.getDesc(), kind, where);
    if (match == null) return handle;
    if (match.dynamic) {
      throw new RewriteException(where + ": can't tell whether the method handle " + handle.getOwner() + "."
          + handle.getName() + handle.getDesc() + " refers to " + match.redirect.from
          + " because part of its class hierarchy can't be found");
    }
    if (match.redirect.denied() || match.redirect.callerLookup) {
      throw new RewriteException(where + ": a method handle constant can't refer to " + match.redirect.from
          + "; look it up at run time instead");
    }
    return target(match.redirect);
  }

  private Object remapConstant(Object constant, String where) {
    if (constant instanceof Handle) return remap((Handle) constant, where);
    if (constant instanceof ConstantDynamic) {
      ConstantDynamic condy = (ConstantDynamic) constant;
      Object[] args = new Object[condy.getBootstrapMethodArgumentCount()];
      boolean changed = false;
      for (int i = 0; i < args.length; i++) {
        Object arg = condy.getBootstrapMethodArgument(i);
        args[i] = remapConstant(arg, where);
        changed |= args[i] != arg;
      }
      Handle bsm = remap(condy.getBootstrapMethod(), where);
      changed |= bsm != condy.getBootstrapMethod();
      return changed ? new ConstantDynamic(condy.getName(), condy.getDescriptor(), bsm, args) : condy;
    }
    return constant;
  }

  private final class MethodRewrite {
    final ClassNode owner;
    final MethodNode method;
    final String originalSuper;
    final String rebasedSuper;
    final String where;
    boolean changed;
    boolean stackChanged;

    MethodRewrite(ClassNode owner, MethodNode method, String originalSuper, String rebasedSuper) {
      this.owner = owner;
      this.method = method;
      this.originalSuper = originalSuper;
      this.rebasedSuper = rebasedSuper;
      this.where = owner.name.replace('/', '.') + "." + method.name + method.desc;
    }

    void run() {
      if (method.instructions.size() == 0) return;
      rewriteConstructorCalls();
      for (AbstractInsnNode insn : method.instructions) {
        if (insn.getOpcode() == Opcodes.NEW && rules.rebaseTarget(((TypeInsnNode) insn).desc) != null) {
          throw new RewriteException(where + ": can't create a plain " + ((TypeInsnNode) insn).desc.replace('/', '.')
              + "; extend it instead");
        }
      }
      for (AbstractInsnNode insn : method.instructions.toArray()) {
        if (insn instanceof MethodInsnNode) {
          rewriteCall((MethodInsnNode) insn);
        } else if (insn instanceof InvokeDynamicInsnNode) {
          rewriteInvokeDynamic((InvokeDynamicInsnNode) insn);
        } else if (insn instanceof LdcInsnNode) {
          LdcInsnNode ldc = (LdcInsnNode) insn;
          Object cst = remapConstant(ldc.cst, where);
          if (cst != ldc.cst) {
            ldc.cst = cst;
            changed = true;
          }
        }
      }
    }

    private void rewriteCall(MethodInsnNode call) {
      if (MethodRef.CONSTRUCTOR.equals(call.name)) return;
      Kind kind = call.getOpcode() == Opcodes.INVOKESTATIC ? Kind.STATIC : Kind.INSTANCE;
      Match match = match(call.owner, call.name, call.desc, kind, where);
      if (match == null) return;
      AbstractInsnNode replacement;
      Redirect redirect = match.redirect;
      if (call.getOpcode() == Opcodes.INVOKESPECIAL && !match.dynamic && rules.keepsSuperCalls(redirect.from)) return;
      if (!match.dynamic && redirect.denied()) {
        InsnList thrower = new InsnList();
        Type[] args = Type.getArgumentTypes(call.desc);
        for (int i = args.length - 1; i >= 0; i--) {
          thrower.add(new InsnNode(args[i].getSize() == 2 ? Opcodes.POP2 : Opcodes.POP));
        }
        if (kind == Kind.INSTANCE) thrower.add(new InsnNode(Opcodes.POP));
        thrower.add(new LdcInsnNode(redirect.from.toString()));
        thrower.add(new MethodInsnNode(Opcodes.INVOKESTATIC, DENIED_OWNER, "denied", DENIED_DESCRIPTOR, false));
        thrower.add(new InsnNode(Opcodes.ATHROW));
        method.instructions.insertBefore(call, thrower);
        method.instructions.remove(call);
        changed = true;
        stackChanged = true;
        return;
      }
      if (!match.dynamic) {
        if (redirect.callerLookup) {
          method.instructions.insertBefore(call, lookupCall());
          stackChanged = true;
        }
        replacement = targetCall(redirect.to);
      } else {
        if ((owner.version & 0xFFFF) < Opcodes.V1_7) {
          throw new RewriteException(where + ": can't tell whether " + call.owner + "." + call.name + call.desc
              + " refers to " + match.redirect.from + ", and this class file is too old for invokedynamic");
        }
        String siteType = call.desc;
        if (kind == Kind.INSTANCE) {
          Type type = Type.getMethodType(call.desc);
          Type[] args = type.getArgumentTypes();
          Type[] withReceiver = new Type[args.length + 1];
          withReceiver[0] = call.owner.startsWith("[") ? Type.getType(call.owner) : Type.getObjectType(call.owner);
          System.arraycopy(args, 0, withReceiver, 1, args.length);
          siteType = Type.getMethodDescriptor(type.getReturnType(), withReceiver);
        }
        Type ownerType = call.owner.startsWith("[") ? Type.getType(call.owner) : Type.getObjectType(call.owner);
        int mode = redirect.denied() ? DISPATCH_DENY : redirect.callerLookup ? DISPATCH_CALLER_LOOKUP : DISPATCH_PLAIN;
        replacement = new InvokeDynamicInsnNode(call.name, siteType, DISPATCH,
            call.getOpcode(), ownerType, redirect.from.owner().replace('/', '.'), mode, target(redirect));
      }
      method.instructions.set(call, replacement);
      changed = true;
    }

    private void rewriteInvokeDynamic(InvokeDynamicInsnNode indy) {
      Handle bsm = remap(indy.bsm, where);
      boolean touched = bsm != indy.bsm;
      Object[] args = indy.bsmArgs.clone();
      for (int i = 0; i < args.length; i++) {
        Object arg = remapConstant(args[i], where);
        touched |= arg != args[i];
        args[i] = arg;
      }
      if (touched) {
        indy.bsm = bsm;
        indy.bsmArgs = args;
        changed = true;
      }
    }

    /**
     * Replaces {@code NEW T; DUP; args...; INVOKESPECIAL T.<init>} with
     * {@code args...; INVOKESTATIC factory}. Stack analysis ties each constructor call to its
     * {@code NEW} and {@code DUP}, so arguments that branch or use invokedynamic are fine.
     */
    private void rewriteConstructorCalls() {
      List<MethodInsnNode> sites = new ArrayList<>();
      for (AbstractInsnNode insn : method.instructions) {
        if (insn.getOpcode() == Opcodes.INVOKESPECIAL) {
          MethodInsnNode call = (MethodInsnNode) insn;
          if (MethodRef.CONSTRUCTOR.equals(call.name)) {
            Redirect redirect = rules.redirect(call.owner, call.name, call.desc);
            boolean superCall = rebasedSuper != null && call.owner.equals(originalSuper);
            if (superCall || (redirect != null && redirect.kind == Kind.CONSTRUCTOR)) sites.add(call);
          }
        }
      }
      if (sites.isEmpty()) return;

      Frame<SourceValue>[] frames;
      try {
        frames = new Analyzer<>(new SourceInterpreter()).analyze(owner.name, method);
      } catch (AnalyzerException e) {
        throw new RewriteException(where + ": could not analyze the method to redirect a constructor call", e);
      }

      InsnList insns = method.instructions;
      List<AbstractInsnNode[]> edits = new ArrayList<>();
      Set<AbstractInsnNode> claimed = new HashSet<>();
      for (MethodInsnNode site : sites) {
        Frame<SourceValue> frame = frames[insns.indexOf(site)];
        if (frame == null) continue; // unreachable
        int receiverIndex = frame.getStackSize() - 1 - Type.getArgumentTypes(site.desc).length;
        SourceValue receiver = frame.getStack(receiverIndex);
        AbstractInsnNode dup = receiver.insns.size() == 1 ? receiver.insns.iterator().next() : null;
        Redirect redirect = rules.redirect(site.owner, site.name, site.desc);
        if (dup != null && dup.getOpcode() == Opcodes.DUP && (redirect == null || redirect.kind != Kind.CONSTRUCTOR)) {
          throw new RewriteException(where + ": can't create a plain " + site.owner.replace('/', '.') + "; extend it instead");
        }
        if (dup == null || dup.getOpcode() != Opcodes.DUP) {
          if (rebasedSuper != null && site.owner.equals(originalSuper) && MethodRef.CONSTRUCTOR.equals(method.name)) {
            edits.add(new AbstractInsnNode[] {null, null, site}); // super(...) call of a rebased class
            continue;
          }
          if (owner.name.equals(site.owner) && MethodRef.CONSTRUCTOR.equals(method.name)) continue; // owner's own this(...) call
          throw new RewriteException(where + ": can't redirect " + site.owner + ".<init>" + site.desc
              + " because the object isn't created with NEW and DUP (a super(...) or this(...) call can't be redirected)");
        }
        // DUP leaves two copies of the new object, both sourced from the DUP: the receiver,
        // and the one just below it that becomes the result.
        AbstractInsnNode created = previousInstruction(dup);
        Frame<SourceValue> atDup = frames[insns.indexOf(dup)];
        boolean shaped = created != null && created.getOpcode() == Opcodes.NEW
            && ((TypeInsnNode) created).desc.equals(site.owner)
            && atDup != null && atDup.getStackSize() > 0
            && atDup.getStack(atDup.getStackSize() - 1).insns.equals(Set.of(created))
            && receiverIndex >= 1
            && frame.getStack(receiverIndex - 1).insns.equals(Set.of(dup));
        if (!shaped || !claimed.add(dup) || !claimed.add(created)) {
          throw new RewriteException(where + ": can't redirect " + site.owner + ".<init>" + site.desc
              + " because the NEW/DUP pattern around it is unusual");
        }
        edits.add(new AbstractInsnNode[] {created, dup, site});
      }
      if (edits.isEmpty()) return;

      for (Frame<SourceValue> frame : frames) {
        if (frame == null) continue;
        for (int i = 0; i < frame.getLocals(); i++) {
          for (AbstractInsnNode source : frame.getLocal(i).insns) {
            if (claimed.contains(source)) {
              throw new RewriteException(where + ": can't redirect a constructor call whose new object is stored in a local variable before it is initialized");
            }
          }
        }
      }

      for (AbstractInsnNode[] edit : edits) {
        MethodInsnNode site = (MethodInsnNode) edit[2];
        if (edit[0] == null) {
          insns.insertBefore(site, lookupCall());
          insns.set(site, new MethodInsnNode(Opcodes.INVOKESPECIAL, rebasedSuper, site.name, withLookup(site.desc), false));
          continue;
        }
        Redirect redirect = rules.redirect(site.owner, site.name, site.desc);
        insns.remove(edit[0]);
        insns.remove(edit[1]);
        if (redirect.callerLookup) insns.insertBefore(site, lookupCall());
        insns.set(site, targetCall(redirect.to));
      }
      changed = true;
      stackChanged = true;
    }
  }

  private static AbstractInsnNode previousInstruction(AbstractInsnNode insn) {
    for (AbstractInsnNode prev = insn.getPrevious(); prev != null; prev = prev.getPrevious()) {
      if (prev.getOpcode() >= 0) return prev;
    }
    return null;
  }
}
