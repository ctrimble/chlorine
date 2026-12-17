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
          + "ILjava/lang/Class;Ljava/lang/String;Ljava/lang/invoke/MethodHandle;)Ljava/lang/invoke/CallSite;";
  static final Handle DISPATCH = new Handle(Opcodes.H_INVOKESTATIC, DISPATCH_OWNER, DISPATCH_NAME, DISPATCH_DESCRIPTOR, false);

  private final RuleSet rules;
  private final Hierarchy hierarchy;

  public ClassRewriter(RuleSet rules, ClassFileLocator locator) {
    this.rules = rules;
    this.hierarchy = new Hierarchy(locator);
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
    ClassNode node = new ClassNode(Opcodes.ASM9);
    new ClassReader(classFile).accept(node, 0);

    boolean changed = false;
    boolean needsFrames = false;
    for (MethodNode method : node.methods) {
      MethodRewrite rewrite = new MethodRewrite(node, method);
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
    return new Handle(Opcodes.H_INVOKESTATIC, to.owner(), to.name(), to.descriptor(), to.ownerInterface());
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
    final String where;
    boolean changed;
    boolean stackChanged;

    MethodRewrite(ClassNode owner, MethodNode method) {
      this.owner = owner;
      this.method = method;
      this.where = owner.name.replace('/', '.') + "." + method.name + method.desc;
    }

    void run() {
      if (method.instructions.size() == 0) return;
      rewriteConstructorCalls();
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
      if (!match.dynamic) {
        MethodRef to = match.redirect.to;
        replacement = new MethodInsnNode(Opcodes.INVOKESTATIC, to.owner(), to.name(), to.descriptor(), to.ownerInterface());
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
        replacement = new InvokeDynamicInsnNode(call.name, siteType, DISPATCH,
            call.getOpcode(), ownerType, match.redirect.from.owner().replace('/', '.'), target(match.redirect));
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
            if (redirect != null && redirect.kind == Kind.CONSTRUCTOR) sites.add(call);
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
        if (dup == null || dup.getOpcode() != Opcodes.DUP) {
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
        MethodRef to = rules.redirect(site.owner, site.name, site.desc).to;
        insns.remove(edit[0]);
        insns.remove(edit[1]);
        insns.set(site, new MethodInsnNode(Opcodes.INVOKESTATIC, to.owner(), to.name(), to.descriptor(), to.ownerInterface()));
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
