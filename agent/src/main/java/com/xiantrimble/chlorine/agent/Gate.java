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

import java.lang.constant.ConstantDesc;
import java.lang.constant.DirectMethodHandleDesc;
import java.lang.constant.DynamicCallSiteDesc;
import java.lang.constant.DynamicConstantDesc;
import java.lang.constant.MethodHandleDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.CallSite;
import java.lang.invoke.ConstantCallSite;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandleInfo;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodHandles.Lookup;
import java.lang.invoke.MethodHandles.Lookup.ClassOption;
import java.lang.invoke.MethodType;
import java.lang.reflect.AccessibleObject;
import java.lang.reflect.Constructor;
import java.lang.reflect.InaccessibleObjectException;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.xiantrimble.chlorine.agent.Redirect.Kind;

/**
 * What rewritten code calls in place of the JDK's ways of reaching a method by name: reflection,
 * method handle lookups, constant descriptions and hidden classes. Each method behaves like the
 * JDK member it stands in for, except that a redirected method lands on its replacement. Callers
 * never need this class directly; the agent sends calls here.
 *
 * <p>The agent can't change the JDK's own classes, so a rule on a JDK method, such as
 * {@code URL.getHost()}, works by changing how other classes call it. Rewriting call sites covers
 * direct calls and method references; this class covers the routes that pick a method at run
 * time.
 *
 * <p>Methods that take the caller's {@link Lookup} last check access the way the JDK member would
 * for that caller. Their overloads without it, used for method handle constants, check access as
 * {@link MethodHandles#publicLookup()} would.
 *
 * <p>This class also links rewritten calls to replacements: {@link #replacement} finds each
 * replacement through the loader that loaded the rules, so a class whose own loader can't see
 * the replacement still reaches it.
 */
public final class Gate {
  private Gate() {}

  private static final String AGENT_PACKAGE = "com.xiantrimble.chlorine.agent.";

  /** What an installed agent tells the gate. */
  record State(AgentRules rules, ClassLoader replacements, ClassRedirector redirector) {}

  private static volatile State state;

  static synchronized void install(State next) {
    if (state != null) throw new IllegalStateException("chlorine-agent is already installed in this JVM");
    state = Objects.requireNonNull(next);
  }

  private static AgentRules rules() {
    State current = state;
    return current == null ? AgentRules.EMPTY : current.rules();
  }

  private static ClassRedirector redirector() {
    State current = state;
    return current == null ? new ClassRedirector(AgentRules.EMPTY) : current.redirector();
  }

  /** The loader replacements come from: the rules' loader once installed, else the class's own. */
  private static ClassLoader replacementLoader(Class<?> user) {
    State current = state;
    return current == null ? user.getClassLoader() : current.replacements();
  }

  // ---------------------------------------------------------------- linking replacements

  /**
   * The bootstrap method of every rewritten call to a replacement. It links only replacements
   * the rules name, so it can't be used to reach other classes in the rules' loader.
   *
   * @param owner the replacement's binary name
   */
  public static CallSite replacement(Lookup caller, String name, MethodType type, String owner)
      throws ReflectiveOperationException {
    State current = state;
    if (current != null && current.rules().list().stream().map(Redirect::to).noneMatch(to ->
        to.owner().equals(owner.replace('.', '/')) && to.name().equals(name)
            && to.descriptor().equals(type.toMethodDescriptorString()))) {
      throw new IllegalAccessException(owner + "." + name + type + " isn't a replacement the rules name");
    }
    Class<?> replacement = Class.forName(owner, false, replacementLoader(caller.lookupClass()));
    return new ConstantCallSite(MethodHandles.publicLookup().findStatic(replacement, name, type));
  }

  // ---------------------------------------------------------------- reflection

  /** Stands in for {@link Method#invoke}. */
  public static Object invoke(Method method, Object target, Object[] args, Lookup caller)
      throws IllegalAccessException, InvocationTargetException {
    boolean isStatic = Modifier.isStatic(method.getModifiers());
    MethodHandle handle = caller.unreflect(method);
    MethodHandle sealed = target(method.getDeclaringClass(), method.getName(),
        MethodType.methodType(method.getReturnType(), method.getParameterTypes()),
        isStatic ? Kind.STATIC : Kind.INSTANCE, caller);
    if (sealed != null) handle = adapt(sealed, handle);
    Object[] actual = args == null ? new Object[0] : args.clone();
    if (!isStatic) {
      if (target == null) throw new NullPointerException("Cannot invoke " + method + " on null");
      if (!method.getDeclaringClass().isInstance(target)) {
        throw new IllegalArgumentException("object is not an instance of declaring class");
      }
    }
    checkArguments(method.getParameterTypes(), actual);
    return call(handle.asFixedArity(), isStatic ? actual : prepend(target, actual));
  }

  /** {@link #invoke(Method, Object, Object[], Lookup)} for method handles. */
  public static Object invoke(Method method, Object target, Object[] args)
      throws IllegalAccessException, InvocationTargetException {
    return invoke(method, target, args, MethodHandles.publicLookup());
  }

  /** Stands in for {@link Constructor#newInstance}. */
  public static Object newInstance(Constructor<?> constructor, Object[] args, Lookup caller)
      throws InstantiationException, IllegalAccessException, InvocationTargetException {
    Class<?> declaring = constructor.getDeclaringClass();
    if (Modifier.isAbstract(declaring.getModifiers())) throw new InstantiationException(declaring.getName());
    if (declaring.isEnum()) throw new IllegalArgumentException("Cannot reflectively create enum objects");
    MethodHandle handle = caller.unreflectConstructor(constructor);
    MethodHandle sealed = target(declaring, Member.CONSTRUCTOR,
        MethodType.methodType(void.class, constructor.getParameterTypes()), Kind.CONSTRUCTOR, caller);
    if (sealed != null) handle = adapt(sealed, handle);
    Object[] actual = args == null ? new Object[0] : args.clone();
    checkArguments(constructor.getParameterTypes(), actual);
    return call(handle.asFixedArity(), actual);
  }

  /** {@link #newInstance(Constructor, Object[], Lookup)} for method handles. */
  public static Object newInstance(Constructor<?> constructor, Object[] args)
      throws InstantiationException, IllegalAccessException, InvocationTargetException {
    return newInstance(constructor, args, MethodHandles.publicLookup());
  }

  /** Stands in for {@link Class#newInstance}. */
  public static Object newInstance(Class<?> type, Lookup caller) throws InstantiationException, IllegalAccessException {
    Constructor<?> constructor;
    try {
      constructor = type.getDeclaredConstructor();
    } catch (NoSuchMethodException e) {
      throw (InstantiationException) new InstantiationException(type.getName()).initCause(e);
    }
    try {
      return newInstance(constructor, new Object[0], caller);
    } catch (InvocationTargetException e) {
      throw Gate.<RuntimeException>sneaky(e.getCause());
    }
  }

  /** {@link #newInstance(Class, Lookup)} for method handles. */
  public static Object newInstance(Class<?> type) throws InstantiationException, IllegalAccessException {
    return newInstance(type, MethodHandles.publicLookup());
  }

  /** Stands in for {@link InvocationHandler#invokeDefault(Object, Method, Object...)}. */
  public static Object invokeDefault(Object proxy, Method method, Object[] args, Lookup caller) throws Throwable {
    Class<?> declaring = method.getDeclaringClass();
    Object[] actual = args == null ? new Object[0] : args.clone();
    // invokeDefault is caller-sensitive: bind it to the caller, not to this class.
    MethodHandle invoker = caller.findStatic(InvocationHandler.class, "invokeDefault",
        MethodType.methodType(Object.class, Object.class, Method.class, Object[].class));
    MethodType memberType = MethodType.methodType(method.getReturnType(), method.getParameterTypes());
    MethodHandle sealed = target(declaring, method.getName(), memberType, Kind.INSTANCE, caller);
    if (sealed == null) return invoker.invoke(proxy, method, actual);
    // Let the JDK's checks run as they would, then run the replacement instead.
    if (proxy == null || !Proxy.isProxyClass(proxy.getClass())) {
      throw new IllegalArgumentException("'proxy' is not a proxy instance");
    }
    if (!method.isDefault() || !declaring.isInstance(proxy)) {
      throw new IllegalArgumentException(method + " is not a default method of a proxy interface of " + proxy.getClass());
    }
    checkArguments(method.getParameterTypes(), actual);
    MethodHandle original = MethodHandles.insertArguments(invoker, 1, method)
        .asCollector(Object[].class, method.getParameterCount())
        .asType(memberType.insertParameterTypes(0, declaring));
    return adapt(sealed, original).asFixedArity().invokeWithArguments(prepend(proxy, actual));
  }

  /** {@link #invokeDefault(Object, Method, Object[], Lookup)} for method handles. */
  public static Object invokeDefault(Object proxy, Method method, Object[] args) throws Throwable {
    return invokeDefault(proxy, method, args, MethodHandles.publicLookup());
  }

  /** Stands in for {@link AccessibleObject#setAccessible(boolean)}; the agent's own members stay closed. */
  public static void setAccessible(AccessibleObject object, boolean flag, Lookup caller) throws Throwable {
    if (flag) checkNotAgent(object);
    // setAccessible checks the caller's module, so call it as the caller.
    caller.findVirtual(AccessibleObject.class, "setAccessible", MethodType.methodType(void.class, boolean.class))
        .invoke(object, flag);
  }

  /** {@link #setAccessible(AccessibleObject, boolean, Lookup)} for method handles. */
  public static void setAccessible(AccessibleObject object, boolean flag) throws Throwable {
    if (flag) checkNotAgent(object);
    object.setAccessible(flag);
  }

  /** Stands in for {@link AccessibleObject#setAccessible(AccessibleObject[], boolean)}. */
  public static void setAccessible(AccessibleObject[] objects, boolean flag, Lookup caller) throws Throwable {
    // Check and pass a copy: another thread could change the caller's array after the check.
    AccessibleObject[] copy = objects.clone();
    if (flag) for (AccessibleObject object : copy) checkNotAgent(object);
    caller.findStatic(AccessibleObject.class, "setAccessible",
        MethodType.methodType(void.class, AccessibleObject[].class, boolean.class)).invoke(copy, flag);
  }

  /** {@link #setAccessible(AccessibleObject[], boolean, Lookup)} for method handles. */
  public static void setAccessible(AccessibleObject[] objects, boolean flag) {
    AccessibleObject[] copy = objects.clone();
    if (flag) for (AccessibleObject object : copy) checkNotAgent(object);
    AccessibleObject.setAccessible(copy, flag);
  }

  /** Stands in for {@link AccessibleObject#trySetAccessible()}; false for the agent's own members. */
  public static boolean trySetAccessible(AccessibleObject object, Lookup caller) throws Throwable {
    if (isAgent(object)) return false;
    return (boolean) caller.findVirtual(AccessibleObject.class, "trySetAccessible", MethodType.methodType(boolean.class))
        .invoke(object);
  }

  /** {@link #trySetAccessible(AccessibleObject, Lookup)} for method handles. */
  public static boolean trySetAccessible(AccessibleObject object) {
    return !isAgent(object) && object.trySetAccessible();
  }

  /** Stands in for {@link MethodHandles#privateLookupIn}; the agent's own classes stay closed. */
  public static Lookup privateLookupIn(Class<?> target, Lookup lookup, Lookup caller) throws IllegalAccessException {
    if (isAgent(target)) throw new IllegalAccessException("chlorine-agent doesn't allow private access to " + target.getName());
    return MethodHandles.privateLookupIn(target, lookup);
  }

  /** {@link #privateLookupIn(Class, Lookup, Lookup)} for method handles. */
  public static Lookup privateLookupIn(Class<?> target, Lookup lookup) throws IllegalAccessException {
    return privateLookupIn(target, lookup, lookup);
  }

  // ---------------------------------------------------------------- method handles

  /** Stands in for {@link Lookup#findStatic}. */
  public static MethodHandle findStatic(Lookup lookup, Class<?> refc, String name, MethodType type)
      throws NoSuchMethodException, IllegalAccessException {
    return sealDirect(lookup, lookup.findStatic(refc, name, type), refc, Kind.STATIC);
  }

  /** Stands in for {@link Lookup#findVirtual}. */
  public static MethodHandle findVirtual(Lookup lookup, Class<?> refc, String name, MethodType type)
      throws NoSuchMethodException, IllegalAccessException {
    return sealDirect(lookup, lookup.findVirtual(refc, name, type), refc, Kind.INSTANCE);
  }

  /** Stands in for {@link Lookup#findSpecial}. */
  public static MethodHandle findSpecial(Lookup lookup, Class<?> refc, String name, MethodType type,
      Class<?> specialCaller) throws NoSuchMethodException, IllegalAccessException {
    return sealDirect(lookup, lookup.findSpecial(refc, name, type, specialCaller), refc, Kind.INSTANCE);
  }

  /** Stands in for {@link Lookup#findConstructor}. */
  public static MethodHandle findConstructor(Lookup lookup, Class<?> refc, MethodType type)
      throws NoSuchMethodException, IllegalAccessException {
    MethodHandle handle = lookup.findConstructor(refc, type);
    MethodHandle sealed = target(refc, Member.CONSTRUCTOR, type, Kind.CONSTRUCTOR, lookup);
    return sealed == null ? handle : adapt(sealed, handle);
  }

  /** Stands in for {@link Lookup#bind}. */
  public static MethodHandle bind(Lookup lookup, Object receiver, String name, MethodType type)
      throws NoSuchMethodException, IllegalAccessException {
    MethodHandle handle = lookup.bind(receiver, name, type);
    Class<?> declaring = declaringClass(receiver.getClass(), name, type);
    if (declaring == null) return handle;
    MethodHandle sealed = target(declaring, name, type, Kind.INSTANCE, lookup);
    return sealed == null ? handle : adapt(sealed.bindTo(receiver), handle);
  }

  /** Stands in for {@link Lookup#unreflect}. */
  public static MethodHandle unreflect(Lookup lookup, Method method) throws IllegalAccessException {
    Kind kind = Modifier.isStatic(method.getModifiers()) ? Kind.STATIC : Kind.INSTANCE;
    return sealMethod(lookup, lookup.unreflect(method), method, kind);
  }

  /** Stands in for {@link Lookup#unreflectSpecial}. */
  public static MethodHandle unreflectSpecial(Lookup lookup, Method method, Class<?> specialCaller)
      throws IllegalAccessException {
    return sealMethod(lookup, lookup.unreflectSpecial(method, specialCaller), method, Kind.INSTANCE);
  }

  /** Stands in for {@link Lookup#unreflectConstructor}. */
  public static MethodHandle unreflectConstructor(Lookup lookup, Constructor<?> constructor)
      throws IllegalAccessException {
    MethodHandle handle = lookup.unreflectConstructor(constructor);
    MethodHandle sealed = target(constructor.getDeclaringClass(), Member.CONSTRUCTOR,
        MethodType.methodType(void.class, constructor.getParameterTypes()), Kind.CONSTRUCTOR, lookup);
    return sealed == null ? handle : adapt(sealed, handle);
  }

  // ---------------------------------------------------------------- hidden classes

  /** Stands in for {@link Lookup#defineHiddenClass}: the class is rewritten first. */
  public static Lookup defineHiddenClass(Lookup lookup, byte[] bytes, boolean initialize, ClassOption[] options)
      throws IllegalAccessException {
    return lookup.defineHiddenClass(rewrite(lookup, bytes), initialize, options);
  }

  /** Stands in for {@link Lookup#defineHiddenClassWithClassData}: the class is rewritten first. */
  public static Lookup defineHiddenClassWithClassData(Lookup lookup, byte[] bytes, Object data, boolean initialize,
      ClassOption[] options) throws IllegalAccessException {
    return lookup.defineHiddenClassWithClassData(rewrite(lookup, bytes), data, initialize, options);
  }

  /** The JVM hands hidden classes to no transformer, so they are rewritten here. */
  private static byte[] rewrite(Lookup lookup, byte[] bytes) {
    byte[] copy = bytes.clone();
    byte[] rewritten;
    try {
      rewritten = redirector().rewrite(lookup.lookupClass().getClassLoader(), copy);
    } catch (RuntimeException e) {
      // Bytes this can't read must not reach the JVM, which might read them differently.
      throw (ClassFormatError) new ClassFormatError("chlorine-agent could not read a hidden class: " + e).initCause(e);
    }
    return rewritten == null ? copy : rewritten;
  }

  // ---------------------------------------------------------------- constant descriptions

  /** Stands in for {@link ConstantDesc#resolveConstantDesc}. */
  public static Object resolveConstantDesc(ConstantDesc desc, Lookup lookup) throws ReflectiveOperationException {
    Method implementation = implementation(desc.getClass(), Gates.RESOLVE_CONSTANT);
    if (implementation != null && !isJdk(implementation.getDeclaringClass())) {
      return desc.resolveConstantDesc(lookup); // the class's own code, which is rewritten
    }
    return resolveJdk(desc, lookup);
  }

  /** Stands in for {@link MethodHandleDesc#resolveConstantDesc}. */
  public static MethodHandle resolveMethodHandleDesc(MethodHandleDesc desc, Lookup lookup)
      throws ReflectiveOperationException {
    return (MethodHandle) resolveConstantDesc(desc, lookup);
  }

  /**
   * Stands in for {@link DynamicCallSiteDesc#resolveCallSiteDesc}: does what the JDK does, with
   * the bootstrap method and every argument resolved here.
   */
  public static CallSite resolveCallSiteDesc(DynamicCallSiteDesc desc, Lookup lookup) throws Throwable {
    MethodHandle bootstrap = (MethodHandle) resolveConstantDesc(desc.bootstrapMethod(), lookup);
    ConstantDesc[] constants = desc.bootstrapArgs();
    Object[] args = new Object[constants.length + 3];
    args[0] = lookup;
    args[1] = desc.invocationName();
    args[2] = desc.invocationType().resolveConstantDesc(lookup);
    for (int i = 0; i < constants.length; i++) args[3 + i] = resolveConstantDesc(constants[i], lookup);
    return (CallSite) bootstrap.invokeWithArguments(args);
  }

  /**
   * Stands in for a virtual call to a method named {@code resolveConstantDesc} or
   * {@code resolveCallSiteDesc} through a class that isn't the JDK's own, such as a subclass
   * of {@link DynamicConstantDesc}. The JDK's code is replaced; anyone else's runs as it is.
   *
   * @param owner the binary name of the class the call names
   */
  public static Object resolveVirtual(Object receiver, Lookup lookup, String owner, String name, String descriptor,
      Lookup caller) throws Throwable {
    Objects.requireNonNull(receiver);
    Method implementation = implementation(receiver.getClass(), name);
    if (implementation == null || isJdk(implementation.getDeclaringClass())) {
      Object resolved = resolveJdk(receiver, lookup, name);
      if (resolved != NOT_JDK) return resolved;
    }
    MethodType type = MethodType.fromMethodDescriptorString(descriptor, caller.lookupClass().getClassLoader());
    return caller.findVirtual(caller.findClass(owner), name, type).invoke(receiver, lookup);
  }

  /** Stands in for a super call to a method named like {@link #resolveVirtual}'s. */
  public static Object resolveSpecial(Object receiver, Lookup lookup, String owner, String name, String descriptor,
      Lookup caller) throws Throwable {
    Objects.requireNonNull(receiver);
    Class<?> ownerClass = caller.findClass(owner);
    Method implementation = implementation(ownerClass, name);
    if (implementation == null || isJdk(implementation.getDeclaringClass())) {
      Object resolved = resolveJdk(receiver, lookup, name);
      if (resolved != NOT_JDK) return resolved;
    }
    MethodType type = MethodType.fromMethodDescriptorString(descriptor, caller.lookupClass().getClassLoader());
    return caller.findSpecial(ownerClass, name, type, caller.lookupClass()).invoke(receiver, lookup);
  }

  private static final Object NOT_JDK = new Object();

  private static Object resolveJdk(Object receiver, Lookup lookup, String name) throws Throwable {
    if (Gates.RESOLVE_CALL_SITE.equals(name)) {
      return receiver instanceof DynamicCallSiteDesc desc ? resolveCallSiteDesc(desc, lookup) : NOT_JDK;
    }
    return receiver instanceof ConstantDesc desc ? resolveJdk(desc, lookup) : NOT_JDK;
  }

  /**
   * Resolves a description the way the JDK's own code would, with every method handle in it,
   * however deep, resolved here.
   */
  private static Object resolveJdk(ConstantDesc desc, Lookup lookup) throws ReflectiveOperationException {
    if (desc instanceof DirectMethodHandleDesc direct) return resolveDirect(direct, lookup);
    if (desc instanceof DynamicConstantDesc<?> dynamic) return resolveDynamic(dynamic, lookup);
    return desc.resolveConstantDesc(lookup);
  }

  /** What {@link DynamicConstantDesc#resolveConstantDesc} does, with the parts resolved here. */
  private static Object resolveDynamic(DynamicConstantDesc<?> desc, Lookup lookup) throws ReflectiveOperationException {
    try {
      MethodHandle bootstrap = (MethodHandle) resolveConstantDesc(desc.bootstrapMethod(), lookup);
      if (bootstrap.type().parameterCount() < 2 || !Lookup.class.isAssignableFrom(bootstrap.type().parameterType(0))) {
        throw new BootstrapMethodError("Invalid bootstrap method declared for resolving a dynamic constant: "
            + desc.bootstrapMethod());
      }
      ConstantDesc[] constants = desc.bootstrapArgs();
      Object[] args = new Object[constants.length + 3];
      args[0] = lookup;
      args[1] = desc.constantName();
      args[2] = desc.constantType().resolveConstantDesc(lookup);
      for (int i = 0; i < constants.length; i++) args[3 + i] = resolveConstantDesc(constants[i], lookup);
      return bootstrap.invokeWithArguments(args);
    } catch (Error | ReflectiveOperationException e) {
      throw e;
    } catch (Throwable t) {
      throw new BootstrapMethodError(t);
    }
  }

  private static MethodHandle resolveDirect(DirectMethodHandleDesc desc, Lookup lookup)
      throws ReflectiveOperationException {
    Class<?> owner = desc.owner().resolveConstantDesc(lookup);
    String name = desc.methodName();
    return switch (desc.kind()) {
      case STATIC, INTERFACE_STATIC -> findStatic(lookup, owner, name, methodType(desc, lookup));
      case VIRTUAL, INTERFACE_VIRTUAL -> findVirtual(lookup, owner, name, methodType(desc, lookup));
      case SPECIAL, INTERFACE_SPECIAL -> findSpecial(lookup, owner, name, methodType(desc, lookup), lookup.lookupClass());
      case CONSTRUCTOR -> findConstructor(lookup, owner, methodType(desc, lookup));
      default -> desc.resolveConstantDesc(lookup); // fields aren't redirected
    };
  }

  private static MethodType methodType(DirectMethodHandleDesc desc, Lookup lookup) throws ReflectiveOperationException {
    return MethodTypeDesc.ofDescriptor(desc.lookupDescriptor()).resolveConstantDesc(lookup);
  }

  // ---------------------------------------------------------------- applying the rules

  private static MethodHandle sealDirect(Lookup lookup, MethodHandle handle, Class<?> refc, Kind kind) {
    Class<?> declaring;
    String name;
    MethodType type;
    try {
      MethodHandleInfo info = lookup.revealDirect(handle);
      declaring = info.getDeclaringClass();
      name = info.getName();
      type = info.getMethodType();
    } catch (IllegalArgumentException e) {
      return handle;
    }
    MethodHandle sealed = target(declaring, name, type, kind, lookup);
    return sealed == null ? handle : adapt(sealed, handle);
  }

  private static MethodHandle sealMethod(Lookup lookup, MethodHandle handle, Method method, Kind kind) {
    MethodHandle sealed = target(method.getDeclaringClass(), method.getName(),
        MethodType.methodType(method.getReturnType(), method.getParameterTypes()), kind, lookup);
    return sealed == null ? handle : adapt(sealed, handle);
  }

  /**
   * What a reflective call or handle for this member should run instead: its replacement, a
   * Gate method, or null to run the member itself. A replacement or Gate method takes the
   * receiver first, as a handle to an instance method does.
   */
  static MethodHandle target(Class<?> declaring, String name, MethodType type, Kind kind, Lookup caller) {
    if (declaring.isHidden()) return null; // hidden classes are rewritten when they are defined
    String owner = declaring.getName().replace('.', '/');
    String descriptor = type.toMethodDescriptorString();
    Redirect redirect = rules().redirectFor(kind, owner, name, descriptor);
    try {
      if (redirect != null) {
        Member to = redirect.to();
        ClassLoader loader = replacementLoader(declaring);
        Class<?> replacement = Class.forName(to.owner().replace('/', '.'), false, loader);
        return MethodHandles.publicLookup().findStatic(replacement, to.name(),
            MethodType.fromMethodDescriptorString(to.descriptor(), loader));
      }
      Gates.Entry entry = Gates.entry(owner, name, descriptor);
      if (entry == null) return null;
      MethodHandle gate = MethodHandles.lookup().findStatic(Gate.class, entry.gateName(),
          MethodType.fromMethodDescriptorString(entry.gateDescriptor(), null));
      if (!entry.withCaller()) return gate;
      MethodHandle withCaller = MethodHandles.lookup().findStatic(Gate.class, entry.gateName(),
          MethodType.fromMethodDescriptorString(entry.callType().descriptorString(), null));
      return MethodHandles.insertArguments(withCaller, withCaller.type().parameterCount() - 1, caller);
    } catch (ReflectiveOperationException e) {
      throw new LinkageError("chlorine-agent could not find what replaces " + owner.replace('/', '.') + "." + name
          + descriptor, e);
    }
  }

  /** {@code target} shaped like {@code original}. */
  private static MethodHandle adapt(MethodHandle target, MethodHandle original) {
    MethodHandle adapted = target.asType(original.asFixedArity().type());
    return original.isVarargsCollector() ? adapted.asVarargsCollector(original.type().lastParameterType()) : adapted;
  }

  /** The class that declares the method a virtual call on {@code type} reaches, or null. */
  private static Class<?> declaringClass(Class<?> type, String name, MethodType methodType) {
    for (Class<?> c = type; c != null; c = c.getSuperclass()) {
      for (Method method : c.getDeclaredMethods()) {
        if (matches(method, name, methodType)) return c;
      }
    }
    for (Class<?> c = type; c != null; c = c.getSuperclass()) {
      for (Class<?> face : c.getInterfaces()) {
        Class<?> found = declaringInterface(face, name, methodType);
        if (found != null) return found;
      }
    }
    return null;
  }

  private static Class<?> declaringInterface(Class<?> face, String name, MethodType methodType) {
    for (Method method : face.getDeclaredMethods()) {
      if (matches(method, name, methodType)) return face;
    }
    for (Class<?> parent : face.getInterfaces()) {
      Class<?> found = declaringInterface(parent, name, methodType);
      if (found != null) return found;
    }
    return null;
  }

  private static boolean matches(Method method, String name, MethodType type) {
    return !Modifier.isStatic(method.getModifiers()) && method.getName().equals(name)
        && method.getReturnType() == type.returnType()
        && java.util.Arrays.equals(method.getParameterTypes(), type.parameterArray());
  }

  /** The first class from {@code type} up that has code for {@code name(Lookup)}, or null. */
  private static Method implementation(Class<?> type, String name) {
    for (Class<?> c = type; c != null; c = c.getSuperclass()) {
      for (Method method : c.getDeclaredMethods()) {
        if (method.getName().equals(name) && !Modifier.isAbstract(method.getModifiers())
            && !Modifier.isStatic(method.getModifiers()) && method.getParameterCount() == 1
            && method.getParameterTypes()[0] == Lookup.class) {
          return method;
        }
      }
    }
    return null;
  }

  private static boolean isJdk(Class<?> type) {
    ClassLoader loader = type.getClassLoader();
    return loader == null || loader == ClassLoader.getPlatformClassLoader();
  }

  private static boolean isAgent(Class<?> type) {
    return type.getName().startsWith(AGENT_PACKAGE);
  }

  private static boolean isAgent(AccessibleObject object) {
    return object instanceof java.lang.reflect.Member member && isAgent(member.getDeclaringClass());
  }

  private static void checkNotAgent(AccessibleObject object) {
    if (isAgent(object)) {
      throw new InaccessibleObjectException("chlorine-agent doesn't allow access checks to be suppressed for "
          + ((java.lang.reflect.Member) object).getDeclaringClass().getName());
    }
  }

  // ---------------------------------------------------------------- helpers

  private static Object call(MethodHandle handle, Object[] arguments) throws InvocationTargetException {
    try {
      return handle.invokeWithArguments(arguments);
    } catch (Throwable t) {
      throw new InvocationTargetException(t);
    }
  }

  private static Object[] prepend(Object first, Object[] rest) {
    Object[] all = new Object[rest.length + 1];
    all[0] = first;
    System.arraycopy(rest, 0, all, 1, rest.length);
    return all;
  }

  private static final Map<Class<?>, Class<?>> WRAPPERS = Map.of(boolean.class, Boolean.class, byte.class, Byte.class,
      char.class, Character.class, short.class, Short.class, int.class, Integer.class, long.class, Long.class,
      float.class, Float.class, double.class, Double.class);

  private static final Map<Class<?>, Set<Class<?>>> WIDENING = Map.of(
      short.class, Set.of(Byte.class),
      int.class, Set.of(Byte.class, Short.class, Character.class),
      long.class, Set.of(Byte.class, Short.class, Character.class, Integer.class),
      float.class, Set.of(Byte.class, Short.class, Character.class, Integer.class, Long.class),
      double.class, Set.of(Byte.class, Short.class, Character.class, Integer.class, Long.class, Float.class));

  /** Checks arguments the way reflection does, so a bad argument isn't reported as a target exception. */
  private static void checkArguments(Class<?>[] parameters, Object[] args) {
    if (parameters.length != args.length) {
      throw new IllegalArgumentException("wrong number of arguments: " + args.length + " expected: " + parameters.length);
    }
    for (int i = 0; i < parameters.length; i++) {
      Class<?> parameter = parameters[i];
      Object arg = args[i];
      if (!parameter.isPrimitive()) {
        if (arg != null && !parameter.isInstance(arg)) throw new IllegalArgumentException("argument type mismatch");
      } else if (arg == null || !(WRAPPERS.get(parameter) == arg.getClass()
          || WIDENING.getOrDefault(parameter, Set.of()).contains(arg.getClass()))) {
        throw new IllegalArgumentException("argument type mismatch");
      }
    }
  }

  @SuppressWarnings("unchecked")
  private static <T extends Throwable> T sneaky(Throwable t) throws T {
    throw (T) t;
  }
}
