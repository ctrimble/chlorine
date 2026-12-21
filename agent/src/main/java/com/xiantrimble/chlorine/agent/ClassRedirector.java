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
package com.xiantrimble.chlorine.agent;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassHierarchyResolver;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Instruction;
import java.lang.classfile.MethodModel;
import java.lang.classfile.Opcode;
import java.lang.classfile.PseudoInstruction;
import java.lang.classfile.TypeKind;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.InterfaceMethodRefEntry;
import java.lang.classfile.constantpool.MethodRefEntry;
import java.lang.classfile.constantpool.MemberRefEntry;
import java.lang.classfile.constantpool.PoolEntry;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.NewObjectInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.DirectMethodHandleDesc;
import java.lang.constant.DynamicCallSiteDesc;
import java.lang.constant.DynamicConstantDesc;
import java.lang.constant.MethodHandleDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.reflect.AccessFlag;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.xiantrimble.chlorine.agent.Redirect.Kind;

/**
 * Applies {@link AgentRules} to one class file with the JDK's class-file API
 * ({@code java.lang.classfile}). It does three things:
 *
 * <ul>
 * <li>Replaces the body of every redirected method the class declares with a call to its
 * replacement. Whatever reaches the method, whether a call, reflection, a method handle, a
 * lambda or a hidden class, runs the replacement.
 * <li>Rewrites calls whose owner is a redirected method's owner, so a call to an instance method
 * goes to the replacement even when the receiver overrides it, and {@code new} of a redirected
 * constructor calls its factory.
 * <li>Rewrites method handle constants and bootstrap arguments that refer to redirected members.
 * </ul>
 *
 * <p>When a method can't be rewritten safely, its body is replaced with code that throws
 * {@link LinkageError}, so the original never runs.
 */
final class ClassRedirector {
  private final AgentRules rules;
  private final Set<String> owners;

  ClassRedirector(AgentRules rules) {
    this.rules = rules;
    this.owners = rules.owners();
  }

  /**
   * @param loader the loader the class is defined in, used to read class files when frames
   *     are computed
   * @return the rewritten class file, or null when no rule applies to it
   */
  byte[] rewrite(ClassLoader loader, byte[] classFile) {
    ClassModel model = ClassFile.of().parse(classFile);
    String self = model.thisClass().asInternalName();
    Map<MethodModel, Plan> plans = new HashMap<>();
    boolean mentioned = mentionsRules(model);
    boolean owner = owners.contains(self);
    if (!mentioned && !owner) return null;
    for (MethodModel method : model.methods()) {
      Plan plan = plan(self, method, mentioned);
      if (plan != null) plans.put(method, plan);
    }
    if (plans.isEmpty()) return null;

    ClassFile classFiles = ClassFile.of(ClassFile.ClassHierarchyResolverOption.of(resolver(model, loader)));
    try {
      return classFiles.transformClass(model, (builder, element) -> {
        Plan plan = element instanceof MethodModel method ? plans.get(method) : null;
        if (plan == null) {
          builder.with(element);
        } else {
          builder.transformMethod((MethodModel) element, (methodBuilder, methodElement) -> {
            if (methodElement instanceof CodeModel code) {
              plan.apply(methodBuilder, code);
            } else {
              methodBuilder.with(methodElement);
            }
          });
        }
      });
    } catch (RuntimeException e) {
      // Usually a frame that needs a class no one can find. Keep the originals from running.
      String reason = "chlorine-agent could not rewrite " + self.replace('/', '.') + ": " + e;
      return ClassFile.of().transformClass(model, (builder, element) -> {
        if (element instanceof MethodModel method && plans.containsKey(method)) {
          builder.transformMethod(method, (methodBuilder, methodElement) -> {
            if (methodElement instanceof CodeModel) {
              methodBuilder.withCode(code -> fail(code, reason));
            } else {
              methodBuilder.with(methodElement);
            }
          });
        } else {
          builder.with(element);
        }
      });
    }
  }

  /** A cheap first look: does the constant pool name any member a rule names? */
  private boolean mentionsRules(ClassModel model) {
    for (PoolEntry entry : model.constantPool()) {
      if (entry instanceof MethodRefEntry || entry instanceof InterfaceMethodRefEntry) {
        MemberRefEntry member = (MemberRefEntry) entry;
        if (rules.mentions(member.owner().asInternalName(), member.name().stringValue(), member.type().stringValue())) {
          return true;
        }
      }
    }
    return false;
  }

  private interface Plan {
    void apply(java.lang.classfile.MethodBuilder builder, CodeModel code);
  }

  /** What to do with one method, or null to leave it as it is. */
  private Plan plan(String self, MethodModel method, boolean mentioned) {
    if (method.code().isEmpty()) return null;
    String name = method.methodName().stringValue();
    String descriptor = method.methodType().stringValue();
    boolean isStatic = method.flags().has(AccessFlag.STATIC);
    Redirect own = rules.redirectFor(isStatic ? Kind.STATIC : Kind.INSTANCE, self, name, descriptor);
    if (own != null) {
      return (builder, code) -> builder.withCode(body -> delegate(body, own, isStatic, method.methodTypeSymbol()));
    }
    if (!mentioned) return null;

    CodeModel code = method.code().get();
    String where = self.replace('/', '.') + "." + name + descriptor;
    Scan scan;
    try {
      scan = scan(code, where);
    } catch (Unsafe e) {
      return (builder, ignored) -> builder.withCode(body -> fail(body, e.getMessage()));
    }
    if (!scan.changes) return null;
    return (builder, model) -> builder.transformCode(model, new CallSites(scan));
  }

  /** The body of a redirected method: pass every argument to the replacement and return its result. */
  private static void delegate(CodeBuilder code, Redirect redirect, boolean isStatic, MethodTypeDesc type) {
    int slot = 0;
    if (!isStatic) {
      code.aload(0);
      slot = 1;
    }
    for (ClassDesc parameter : type.parameterList()) {
      TypeKind kind = TypeKind.from(parameter);
      code.loadLocal(kind, slot);
      slot += kind.slotSize();
    }
    Member to = redirect.to();
    code.invokestatic(to.ownerDesc(), to.name(), to.type(), to.ownerIsInterface());
    code.return_(TypeKind.from(type.returnType()));
  }

  private static void fail(CodeBuilder code, String message) {
    ClassDesc error = ClassDesc.of("java.lang.LinkageError");
    code.new_(error);
    code.dup();
    code.ldc(message);
    code.invokespecial(error, ConstantDescs.INIT_NAME, MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
    code.athrow();
  }

  private static final class Unsafe extends Exception {
    private static final long serialVersionUID = 1L;

    Unsafe(String message) {
      super(message);
    }
  }

  /** What a method's code needs, by the position of each element in the code. */
  private static final class Scan {
    final Map<Integer, Redirect> calls = new HashMap<>();
    final Set<Integer> dropped = new HashSet<>();
    final Map<Integer, Redirect> constructions = new HashMap<>();
    final Set<Integer> constants = new HashSet<>();
    boolean changes;
  }

  private record Pending(int index, String type) {}

  private Scan scan(CodeModel code, String where) throws Unsafe {
    Scan scan = new Scan();
    Deque<Pending> news = new ArrayDeque<>();
    List<CodeElement> elements = new ArrayList<>();
    for (CodeElement element : code) elements.add(element);
    for (int i = 0; i < elements.size(); i++) {
      CodeElement element = elements.get(i);
      if (element instanceof NewObjectInstruction create) {
        news.push(new Pending(i, create.className().asInternalName()));
      } else if (element instanceof InvokeInstruction call) {
        String owner = call.owner().asInternalName();
        String name = call.name().stringValue();
        String descriptor = call.type().stringValue();
        if (ConstantDescs.INIT_NAME.equals(name)) {
          if (news.isEmpty() || !news.peek().type().equals(owner)) continue; // this(...) or super(...)
          Pending create = news.pop();
          Redirect redirect = rules.redirectFor(Kind.CONSTRUCTOR, owner, name, descriptor);
          if (redirect == null) continue;
          int dup = nextInstruction(elements, create.index());
          if (dup < 0 || ((Instruction) elements.get(dup)).opcode() != Opcode.DUP) {
            throw new Unsafe(where + ": can't redirect " + redirect.from() + " here, because the new object isn't"
                + " made the usual way (new, dup, invokespecial)");
          }
          scan.dropped.add(create.index());
          scan.dropped.add(dup);
          scan.constructions.put(i, redirect);
          scan.changes = true;
        } else {
          Kind kind = call.opcode() == Opcode.INVOKESTATIC ? Kind.STATIC : Kind.INSTANCE;
          Redirect redirect = rules.redirectFor(kind, owner, name, descriptor);
          if (redirect != null) {
            scan.calls.put(i, redirect);
            scan.changes = true;
          }
        }
      } else if (element instanceof ConstantInstruction constant) {
        ConstantDesc value = constant.constantValue();
        if (remap(value) != value) {
          scan.constants.add(i);
          scan.changes = true;
        }
      } else if (element instanceof InvokeDynamicInstruction indy) {
        DirectMethodHandleDesc bootstrap = indy.bootstrapMethod();
        List<ConstantDesc> args = indy.bootstrapArgs();
        if (remapArgs(args) != args || remapHandle(bootstrap) != bootstrap) {
          scan.constants.add(i);
          scan.changes = true;
        }
      }
    }
    return scan;
  }

  private static int nextInstruction(List<CodeElement> elements, int after) {
    for (int i = after + 1; i < elements.size(); i++) {
      if (elements.get(i) instanceof Instruction) return i;
      if (!(elements.get(i) instanceof PseudoInstruction)) return -1;
    }
    return -1;
  }

  /** Rewrites one method's code from a {@link Scan}, counting elements in the same order. */
  private final class CallSites implements CodeTransform {
    private final Scan scan;
    private int index = -1;

    CallSites(Scan scan) {
      this.scan = scan;
    }

    @Override
    public void accept(CodeBuilder code, CodeElement element) {
      index++;
      if (scan.dropped.contains(index)) return;
      Redirect redirect = scan.calls.get(index);
      if (redirect == null) redirect = scan.constructions.get(index);
      if (redirect != null) {
        Member to = redirect.to();
        code.invokestatic(to.ownerDesc(), to.name(), to.type(), to.ownerIsInterface());
        return;
      }
      if (scan.constants.contains(index)) {
        if (element instanceof ConstantInstruction constant) {
          code.ldc(remap(constant.constantValue()));
        } else {
          InvokeDynamicInstruction indy = (InvokeDynamicInstruction) element;
          code.invokedynamic(DynamicCallSiteDesc.of(remapHandle(indy.bootstrapMethod()), indy.name().stringValue(),
              indy.typeSymbol(), remapArgs(indy.bootstrapArgs()).toArray(new ConstantDesc[0])));
        }
        return;
      }
      code.with(element);
    }
  }

  // ------------------------------------------------------------- constants

  /** The constant with every method handle a rule names replaced; the same object when none is. */
  private ConstantDesc remap(ConstantDesc constant) {
    if (constant instanceof DirectMethodHandleDesc handle) return remapHandle(handle);
    if (constant instanceof DynamicConstantDesc<?> dynamic) {
      DirectMethodHandleDesc original = dynamic.bootstrapMethod();
      List<ConstantDesc> originalArgs = dynamic.bootstrapArgsList();
      DirectMethodHandleDesc bootstrap = remapHandle(original);
      List<ConstantDesc> args = remapArgs(originalArgs);
      if (bootstrap == original && args == originalArgs) return constant;
      return DynamicConstantDesc.ofNamed(bootstrap, dynamic.constantName(), dynamic.constantType(),
          args.toArray(new ConstantDesc[0]));
    }
    return constant;
  }

  private List<ConstantDesc> remapArgs(List<ConstantDesc> args) {
    List<ConstantDesc> remapped = new ArrayList<>(args.size());
    boolean changed = false;
    for (ConstantDesc arg : args) {
      ConstantDesc next = remap(arg);
      changed |= next != arg;
      remapped.add(next);
    }
    return changed ? remapped : args;
  }

  private DirectMethodHandleDesc remapHandle(DirectMethodHandleDesc handle) {
    Kind kind = switch (handle.kind()) {
      case STATIC, INTERFACE_STATIC -> Kind.STATIC;
      case VIRTUAL, INTERFACE_VIRTUAL, SPECIAL, INTERFACE_SPECIAL -> Kind.INSTANCE;
      case CONSTRUCTOR -> Kind.CONSTRUCTOR;
      default -> null;
    };
    if (kind == null) return handle;
    String owner = handle.owner().descriptorString();
    owner = owner.substring(1, owner.length() - 1);
    Redirect redirect = rules.redirectFor(kind, owner, handle.methodName(), handle.lookupDescriptor());
    if (redirect == null) return handle;
    Member to = redirect.to();
    return MethodHandleDesc.ofMethod(
        to.ownerIsInterface() ? DirectMethodHandleDesc.Kind.INTERFACE_STATIC : DirectMethodHandleDesc.Kind.STATIC,
        to.ownerDesc(), to.name(), to.type());
  }

  // ------------------------------------------------------------- frames

  /**
   * Finds class hierarchy facts for frame computation by reading class files, never by loading
   * classes: first the class itself, which may not be anywhere yet, then its loader's resources,
   * then the platform's.
   */
  private static ClassHierarchyResolver resolver(ClassModel model, ClassLoader loader) {
    ClassDesc self = model.thisClass().asSymbol();
    ClassHierarchyResolver own = model.flags().has(AccessFlag.INTERFACE)
        ? ClassHierarchyResolver.of(List.of(self), Map.of())
        : ClassHierarchyResolver.of(List.of(),
            Map.of(self, model.superclass().map(ClassEntry::asSymbol).orElse(ConstantDescs.CD_Object)));
    ClassHierarchyResolver resolver = own;
    if (loader != null) resolver = resolver.orElse(ClassHierarchyResolver.ofResourceParsing(loader));
    return resolver.orElse(ClassHierarchyResolver.ofResourceParsing(ClassLoader.getSystemClassLoader())).cached();
  }
}
