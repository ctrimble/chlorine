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
 * <li>Sends calls to the JDK's ways of reaching a method by name, such as reflection, method
 * handle lookups and hidden classes, to {@link Gate}, which applies the rules to what they reach.
 * This is what makes a rule on a JDK method hold, since the JDK's own classes aren't rewritten.
 * </ul>
 *
 * <p>Calls to a replacement are linked through {@link Gate#replacement}, which finds the
 * replacement through the loader that loaded the rules, so code in a loader that can't see the
 * replacement still reaches it. Class files older than Java 7 can't link that way and call the
 * replacement directly.
 *
 * <p>When a method can't be rewritten safely, its body is replaced with code that throws
 * {@link LinkageError}, so the original never runs.
 */
final class ClassRedirector {
  private static final ClassDesc CD_LOOKUP = ClassDesc.of("java.lang.invoke.MethodHandles$Lookup");
  private static final ClassDesc CD_METHOD_HANDLES = ClassDesc.of("java.lang.invoke.MethodHandles");
  private static final MethodTypeDesc LOOKUP_TYPE = MethodTypeDesc.of(CD_LOOKUP);
  private static final DirectMethodHandleDesc LINK = MethodHandleDesc.ofMethod(DirectMethodHandleDesc.Kind.STATIC,
      Gates.CD_GATE, "replacement", MethodTypeDesc.of(ConstantDescs.CD_CallSite, CD_LOOKUP, ConstantDescs.CD_String,
          ConstantDescs.CD_MethodType, ConstantDescs.CD_String));
  private static final MethodTypeDesc RESOLVE_TYPE = MethodTypeDesc.of(ConstantDescs.CD_Object,
      ConstantDescs.CD_Object, CD_LOOKUP, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String,
      CD_LOOKUP);

  private final AgentRules rules;
  private final Set<String> owners;
  /** The name and descriptor of every redirected method, to tell quickly when a call might inherit one. */
  private final Set<String> methods;
  private final boolean gates;

  ClassRedirector(AgentRules rules) {
    this(rules, true);
  }

  /** @param gates whether to send the JDK's ways of reaching methods by name to {@link Gate} */
  ClassRedirector(AgentRules rules, boolean gates) {
    this.rules = rules;
    this.owners = rules.owners();
    Set<String> methods = new HashSet<>();
    for (Redirect redirect : rules.list()) methods.add(redirect.from().name() + redirect.from().descriptor());
    this.methods = Set.copyOf(methods);
    this.gates = gates;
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
    boolean link = model.majorVersion() >= ClassFile.JAVA_7_VERSION;
    Inheritance inheritance = new Inheritance(model, loader);
    for (MethodModel method : model.methods()) {
      Plan plan = plan(self, method, mentioned, link, inheritance);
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

  /** A cheap first look: does the constant pool name any member a rule or a gate names, or might inherit one? */
  private boolean mentionsRules(ClassModel model) {
    for (PoolEntry entry : model.constantPool()) {
      if (entry instanceof MethodRefEntry || entry instanceof InterfaceMethodRefEntry) {
        MemberRefEntry member = (MemberRefEntry) entry;
        String owner = member.owner().asInternalName();
        String name = member.name().stringValue();
        String descriptor = member.type().stringValue();
        if (rules.mentions(owner, name, descriptor) || methods.contains(name + descriptor)) return true;
        if (gates && (Gates.isGated(owner, name, descriptor) || Gates.isResolve(name, descriptor))) return true;
      }
    }
    return false;
  }

  private interface Plan {
    void apply(java.lang.classfile.MethodBuilder builder, CodeModel code);
  }

  /** What to do with one method, or null to leave it as it is. */
  private Plan plan(String self, MethodModel method, boolean mentioned, boolean link, Inheritance inheritance) {
    if (method.code().isEmpty()) return null;
    String name = method.methodName().stringValue();
    String descriptor = method.methodType().stringValue();
    boolean isStatic = method.flags().has(AccessFlag.STATIC);
    Redirect own = rules.redirectFor(isStatic ? Kind.STATIC : Kind.INSTANCE, self, name, descriptor);
    if (own != null) {
      return (builder, code) -> builder.withCode(body -> delegate(body, own, isStatic, method.methodTypeSymbol(), link));
    }
    if (!mentioned) return null;

    CodeModel code = method.code().get();
    String where = self.replace('/', '.') + "." + name + descriptor;
    Scan scan;
    try {
      scan = scan(code, where, inheritance);
    } catch (Unsafe e) {
      return (builder, ignored) -> builder.withCode(body -> fail(body, e.getMessage()));
    }
    if (!scan.changes) return null;
    return (builder, model) -> builder.transformCode(model, new CallSites(scan, link));
  }

  /** The body of a redirected method: pass every argument to the replacement and return its result. */
  private static void delegate(CodeBuilder code, Redirect redirect, boolean isStatic, MethodTypeDesc type,
      boolean link) {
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
    callReplacement(code, redirect.to(), link);
    code.return_(TypeKind.from(type.returnType()));
  }

  /** A call to a replacement: linked through the gate when the class file allows it. */
  private static void callReplacement(CodeBuilder code, Member to, boolean link) {
    if (link) {
      code.invokedynamic(DynamicCallSiteDesc.of(LINK, to.name(), to.type(), to.owner().replace('/', '.')));
    } else {
      code.invokestatic(to.ownerDesc(), to.name(), to.type(), to.ownerIsInterface());
    }
  }

  /** A call to a gate: the caller's lookup is pushed last when the gate method wants it. */
  private static void callGate(CodeBuilder code, Gates.Entry entry) {
    if (entry.withCaller()) code.invokestatic(CD_METHOD_HANDLES, "lookup", LOOKUP_TYPE);
    code.invokestatic(Gates.CD_GATE, entry.gateName(), entry.callType());
  }

  /** A call to a method named like a constant description's resolve method, which the gate dispatches. */
  private static void callResolve(CodeBuilder code, ResolveCall call) {
    code.ldc(call.owner().replace('/', '.'));
    code.ldc(call.name());
    code.ldc(call.descriptor());
    code.invokestatic(CD_METHOD_HANDLES, "lookup", LOOKUP_TYPE);
    code.invokestatic(Gates.CD_GATE, call.special() ? "resolveSpecial" : "resolveVirtual", RESOLVE_TYPE);
    ClassDesc returned = MethodTypeDesc.ofDescriptor(call.descriptor()).returnType();
    if (!returned.equals(ConstantDescs.CD_Object)) code.checkcast(returned);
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
  private record ResolveCall(String owner, String name, String descriptor, boolean special) {}

  private static final class Scan {
    final Map<Integer, Redirect> calls = new HashMap<>();
    final Map<Integer, Gates.Entry> gateCalls = new HashMap<>();
    final Map<Integer, ResolveCall> resolveCalls = new HashMap<>();
    final Map<Integer, ConstantDesc> remappedConstants = new HashMap<>();
    final Map<Integer, DynamicCallSiteDesc> remappedSites = new HashMap<>();
    final Set<Integer> dropped = new HashSet<>();
    final Map<Integer, Redirect> constructions = new HashMap<>();
    boolean changes;
  }

  private record Pending(int index, String type) {}

  private Scan scan(CodeModel code, String where, Inheritance inheritance) throws Unsafe {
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
          boolean isStatic = call.opcode() == Opcode.INVOKESTATIC;
          Redirect redirect = inheritance.redirect(isStatic ? Kind.STATIC : Kind.INSTANCE, owner, name, descriptor, where);
          if (redirect != null) {
            scan.calls.put(i, redirect);
            scan.changes = true;
            continue;
          }
          if (!gates) continue;
          Gates.Entry entry = Gates.entry(owner, name, descriptor);
          // A super call never reaches a gated JDK member: the gated classes are final, sealed
          // or only extended by code whose super calls run on its own objects.
          if (entry != null && entry.staticMember() == isStatic && call.opcode() != Opcode.INVOKESPECIAL) {
            scan.gateCalls.put(i, entry);
            scan.changes = true;
          } else if (!isStatic && Gates.isResolve(name, descriptor)) {
            scan.resolveCalls.put(i, new ResolveCall(owner, name, descriptor, call.opcode() == Opcode.INVOKESPECIAL));
            scan.changes = true;
          }
        }
      } else if (element instanceof ConstantInstruction constant) {
        ConstantDesc value = constant.constantValue();
        if (gates && reachesJdkResolve(value)) {
          throw new Unsafe(where + ": a method handle to a resolve method of a class that isn't the JDK's own"
              + " can't be checked here");
        }
        ConstantDesc remapped = remap(value, inheritance, where);
        if (remapped != value) {
          scan.remappedConstants.put(i, remapped);
          scan.changes = true;
        }
      } else if (element instanceof InvokeDynamicInstruction indy) {
        DirectMethodHandleDesc bootstrap = indy.bootstrapMethod();
        List<ConstantDesc> args = indy.bootstrapArgs();
        if (gates && (reachesJdkResolve(bootstrap) || args.stream().anyMatch(this::reachesJdkResolve))) {
          throw new Unsafe(where + ": a method handle to a resolve method of a class that isn't the JDK's own"
              + " can't be checked here");
        }
        List<ConstantDesc> remappedArgs = remapArgs(args, inheritance, where);
        DirectMethodHandleDesc remappedBootstrap = remapHandle(bootstrap, inheritance, where);
        if (remappedArgs != args || remappedBootstrap != bootstrap) {
          scan.remappedSites.put(i, DynamicCallSiteDesc.of(remappedBootstrap, indy.name().stringValue(),
              indy.typeSymbol(), remappedArgs.toArray(new ConstantDesc[0])));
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
    private final boolean link;
    private int index = -1;

    CallSites(Scan scan, boolean link) {
      this.scan = scan;
      this.link = link;
    }

    @Override
    public void accept(CodeBuilder code, CodeElement element) {
      index++;
      if (scan.dropped.contains(index)) return;
      Redirect redirect = scan.calls.get(index);
      if (redirect == null) redirect = scan.constructions.get(index);
      if (redirect != null) {
        callReplacement(code, redirect.to(), link);
        return;
      }
      Gates.Entry gate = scan.gateCalls.get(index);
      if (gate != null) {
        callGate(code, gate);
        return;
      }
      ResolveCall resolve = scan.resolveCalls.get(index);
      if (resolve != null) {
        callResolve(code, resolve);
        return;
      }
      ConstantDesc constant = scan.remappedConstants.get(index);
      if (constant != null) {
        code.ldc(constant);
        return;
      }
      DynamicCallSiteDesc site = scan.remappedSites.get(index);
      if (site != null) {
        code.invokedynamic(site);
        return;
      }
      code.with(element);
    }
  }

  // ------------------------------------------------------------- constants

  /** The constant with every method handle a rule or gate names replaced; the same object when none is. */
  private ConstantDesc remap(ConstantDesc constant, Inheritance inheritance, String where) throws Unsafe {
    if (constant instanceof DirectMethodHandleDesc handle) return remapHandle(handle, inheritance, where);
    if (constant instanceof DynamicConstantDesc<?> dynamic) {
      DirectMethodHandleDesc original = dynamic.bootstrapMethod();
      List<ConstantDesc> originalArgs = dynamic.bootstrapArgsList();
      DirectMethodHandleDesc bootstrap = remapHandle(original, inheritance, where);
      List<ConstantDesc> args = remapArgs(originalArgs, inheritance, where);
      if (bootstrap == original && args == originalArgs) return constant;
      return DynamicConstantDesc.ofNamed(bootstrap, dynamic.constantName(), dynamic.constantType(),
          args.toArray(new ConstantDesc[0]));
    }
    return constant;
  }

  private List<ConstantDesc> remapArgs(List<ConstantDesc> args, Inheritance inheritance, String where)
      throws Unsafe {
    List<ConstantDesc> remapped = new ArrayList<>(args.size());
    boolean changed = false;
    for (ConstantDesc arg : args) {
      ConstantDesc next = remap(arg, inheritance, where);
      changed |= next != arg;
      remapped.add(next);
    }
    return changed ? remapped : args;
  }

  private DirectMethodHandleDesc remapHandle(DirectMethodHandleDesc handle, Inheritance inheritance, String where)
      throws Unsafe {
    Kind kind = switch (handle.kind()) {
      case STATIC, INTERFACE_STATIC -> Kind.STATIC;
      case VIRTUAL, INTERFACE_VIRTUAL, SPECIAL, INTERFACE_SPECIAL -> Kind.INSTANCE;
      case CONSTRUCTOR -> Kind.CONSTRUCTOR;
      default -> null;
    };
    if (kind == null) return handle;
    String owner = handle.owner().descriptorString();
    owner = owner.substring(1, owner.length() - 1);
    Redirect redirect = inheritance.redirect(kind, owner, handle.methodName(), handle.lookupDescriptor(), where);
    if (redirect == null) {
      Gates.Entry entry = gates ? Gates.entry(owner, handle.methodName(), handle.lookupDescriptor()) : null;
      if (entry == null || entry.staticMember() != (kind == Kind.STATIC)) return handle;
      return MethodHandleDesc.ofMethod(DirectMethodHandleDesc.Kind.STATIC, Gates.CD_GATE, entry.gateName(),
          entry.handleType());
    }
    Member to = redirect.to();
    return MethodHandleDesc.ofMethod(
        to.ownerIsInterface() ? DirectMethodHandleDesc.Kind.INTERFACE_STATIC : DirectMethodHandleDesc.Kind.STATIC,
        to.ownerDesc(), to.name(), to.type());
  }

  /**
   * True when a constant holds a method handle to a method named like a constant description's
   * resolve method on a class that isn't the JDK's own. Such a handle may reach the JDK's code
   * through a subclass, and a handle can't be sent to the gate the way a call can.
   */
  private boolean reachesJdkResolve(ConstantDesc constant) {
    if (constant instanceof DirectMethodHandleDesc handle) {
      if (handle.kind() == DirectMethodHandleDesc.Kind.STATIC || handle.kind() == DirectMethodHandleDesc.Kind.INTERFACE_STATIC
          || !Gates.isResolve(handle.methodName(), handle.lookupDescriptor())) {
        return false;
      }
      String owner = handle.owner().descriptorString();
      owner = owner.substring(1, owner.length() - 1);
      return !Gates.isGated(owner, handle.methodName(), handle.lookupDescriptor()) && !owner.startsWith("java/");
    }
    if (constant instanceof DynamicConstantDesc<?> dynamic) {
      return reachesJdkResolve(dynamic.bootstrapMethod()) || dynamic.bootstrapArgsList().stream().anyMatch(this::reachesJdkResolve);
    }
    return false;
  }

  // ------------------------------------------------------------- inherited methods

  /**
   * Finds the rule a call reaches when it names a subclass of the redirected method's owner that
   * doesn't override the method. That matters for JDK methods: their bodies aren't rewritten, so
   * the call itself must be. Classes are read from class files, never loaded.
   */
  private final class Inheritance {
    private final ClassModel self;
    private final ClassLoader loader;
    private final Map<String, ClassModel> models = new HashMap<>();

    Inheritance(ClassModel self, ClassLoader loader) {
      this.self = self;
      this.loader = loader;
    }

    Redirect redirect(Kind kind, String owner, String name, String descriptor, String where) throws Unsafe {
      Redirect direct = rules.redirectFor(kind, owner, name, descriptor);
      if (direct != null || kind == Kind.CONSTRUCTOR || !methods.contains(name + descriptor)) return direct;
      String type = owner;
      for (int depth = 0; depth < 100; depth++) {
        if (type.startsWith("[")) return null; // arrays declare nothing a rule could name
        ClassModel model = model(type);
        if (model == null) {
          throw new Unsafe(where + ": can't tell whether a call to " + owner.replace('/', '.') + "." + name + descriptor
              + " reaches a redirected method, because " + type.replace('/', '.') + " can't be found");
        }
        if (declares(model, name, descriptor)) return null; // the class's own method, not a redirected one
        if (model.superclass().isEmpty()) return null;
        type = model.superclass().get().asInternalName();
        Redirect inherited = rules.redirectFor(kind, type, name, descriptor);
        if (inherited != null) return inherited;
      }
      return null;
    }

    private boolean declares(ClassModel model, String name, String descriptor) {
      for (MethodModel method : model.methods()) {
        if (method.methodName().equalsString(name) && method.methodType().equalsString(descriptor)) return true;
      }
      return false;
    }

    private ClassModel model(String type) {
      if (type.equals(self.thisClass().asInternalName())) return self;
      return models.computeIfAbsent(type, this::read);
    }

    private ClassModel read(String type) {
      String resource = type + ".class";
      for (ClassLoader from : new ClassLoader[] {loader, ClassLoader.getSystemClassLoader()}) {
        if (from == null) continue;
        try (java.io.InputStream in = from.getResourceAsStream(resource)) {
          if (in != null) return ClassFile.of().parse(in.readAllBytes());
        } catch (java.io.IOException | IllegalArgumentException e) {
          return null;
        }
      }
      return null;
    }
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
