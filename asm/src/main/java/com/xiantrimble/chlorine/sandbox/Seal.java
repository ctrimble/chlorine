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
package com.xiantrimble.chlorine.sandbox;

import java.io.IOException;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDesc;
import java.lang.constant.DirectMethodHandleDesc;
import java.lang.constant.DynamicConstantDesc;
import java.lang.constant.MethodHandleDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodHandles.Lookup;
import java.lang.invoke.MethodHandles.Lookup.ClassOption;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.lang.reflect.AccessibleObject;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.net.URLStreamHandlerFactory;
import java.nio.ByteBuffer;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.security.CodeSource;
import java.security.ProtectionDomain;
import java.security.SecureClassLoader;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.ResourceBundle;
import java.util.Set;

import com.xiantrimble.chlorine.rewrite.MethodRef;
import com.xiantrimble.chlorine.rewrite.RuleSet.Kind;

/**
 * The checks that sandboxed code calls in place of the JDK's ways of loading, defining,
 * reflecting on and looking up code. The rewriter sends those calls here and passes the
 * caller's own lookup as the last argument, which tells each check which sandbox's rules
 * apply. A lookup that doesn't belong to a sandboxed class is refused.
 *
 * <p>Each method behaves like the JDK method it stands in for, with the sandbox's rules
 * applied to what it reaches.
 */
public final class Seal {
  private Seal() {}

  // ---------------------------------------------------------------- reflection

  /** Stands in for {@link Method#invoke}. */
  public static Object invoke(Method method, Object target, Object[] args, Lookup caller)
      throws IllegalAccessException, InvocationTargetException {
    Sandbox sandbox = Sealing.sandbox(caller);
    sandbox.checkReflective(method.getDeclaringClass());
    boolean isStatic = Modifier.isStatic(method.getModifiers());
    MethodHandle handle = caller.unreflect(method);
    handle = sandbox.seal(handle, MethodRef.of(method), isStatic ? Kind.STATIC : Kind.INSTANCE, caller);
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

  /** Stands in for {@link Constructor#newInstance}. */
  public static Object newInstance(Constructor<?> constructor, Object[] args, Lookup caller)
      throws InstantiationException, IllegalAccessException, InvocationTargetException {
    Sandbox sandbox = Sealing.sandbox(caller);
    Class<?> declaring = constructor.getDeclaringClass();
    sandbox.checkReflective(declaring);
    if (Modifier.isAbstract(declaring.getModifiers())) {
      throw new InstantiationException(declaring.getName());
    }
    if (declaring.isEnum()) {
      throw new IllegalArgumentException("Cannot reflectively create enum objects");
    }
    MethodHandle handle = caller.unreflectConstructor(constructor);
    handle = sandbox.seal(handle, MethodRef.of(constructor), Kind.CONSTRUCTOR, caller);
    Object[] actual = args == null ? new Object[0] : args.clone();
    checkArguments(constructor.getParameterTypes(), actual);
    return call(handle.asFixedArity(), actual);
  }

  /** Stands in for {@link Class#newInstance}. */
  public static Object newInstance(Class<?> type, Lookup caller) throws InstantiationException, IllegalAccessException {
    Sealing.sandbox(caller).checkReflective(type);
    Constructor<?> constructor;
    try {
      constructor = type.getDeclaredConstructor();
    } catch (NoSuchMethodException e) {
      throw (InstantiationException) new InstantiationException(type.getName()).initCause(e);
    }
    try {
      return newInstance(constructor, new Object[0], caller);
    } catch (InvocationTargetException e) {
      throw Seal.<RuntimeException>sneaky(e.getCause());
    }
  }

  /** Stands in for {@link InvocationHandler#invokeDefault(Object, Method, Object...)}. */
  public static Object invokeDefault(Object proxy, Method method, Object[] args, Lookup caller) throws Throwable {
    Sandbox sandbox = Sealing.sandbox(caller);
    Class<?> declaring = method.getDeclaringClass();
    sandbox.checkReflective(declaring);
    Object[] actual = args == null ? new Object[0] : args.clone();
    // invokeDefault is caller-sensitive: bind it to the sandboxed caller, not to this class.
    MethodHandle invoker = caller.findStatic(InvocationHandler.class, "invokeDefault",
        MethodType.methodType(Object.class, Object.class, Method.class, Object[].class));
    if (!sandbox.redirects(MethodRef.of(method), Kind.INSTANCE)) {
      return invoker.invoke(proxy, method, actual);
    }
    // Let the JDK check the proxy, the method and the arguments as it would, then run the
    // replacement in place of the default method.
    if (proxy == null || !Proxy.isProxyClass(proxy.getClass())) {
      throw new IllegalArgumentException("'proxy' is not a proxy instance");
    }
    if (!method.isDefault() || !declaring.isInstance(proxy)) {
      throw new IllegalArgumentException(method + " is not a default method of a proxy interface of " + proxy.getClass());
    }
    checkArguments(method.getParameterTypes(), actual);
    MethodType type = MethodType.methodType(method.getReturnType(), method.getParameterTypes())
        .insertParameterTypes(0, declaring);
    MethodHandle original = MethodHandles.insertArguments(invoker, 1, method)
        .asCollector(Object[].class, method.getParameterCount())
        .asType(type);
    MethodHandle sealed = sandbox.seal(original, MethodRef.of(method), Kind.INSTANCE, caller);
    return sealed.asFixedArity().invokeWithArguments(prepend(proxy, actual));
  }

  /** Stands in for {@link AccessibleObject#setAccessible(boolean)}. */
  public static void setAccessible(AccessibleObject object, boolean flag, Lookup caller) {
    checkAccessible(object, flag, caller);
    object.setAccessible(flag);
  }

  /** Stands in for {@link Method#setAccessible(boolean)}. */
  public static void setAccessible(Method method, boolean flag, Lookup caller) {
    setAccessible((AccessibleObject) method, flag, caller);
  }

  /** Stands in for {@link Constructor#setAccessible(boolean)}. */
  public static void setAccessible(Constructor<?> constructor, boolean flag, Lookup caller) {
    setAccessible((AccessibleObject) constructor, flag, caller);
  }

  /** Stands in for {@link Field#setAccessible(boolean)}. */
  public static void setAccessible(Field field, boolean flag, Lookup caller) {
    setAccessible((AccessibleObject) field, flag, caller);
  }

  /** Stands in for {@link AccessibleObject#setAccessible(AccessibleObject[], boolean)}. */
  public static void setAccessible(AccessibleObject[] objects, boolean flag, Lookup caller) {
    // Check and pass a copy: another thread could change the caller's array after the check.
    AccessibleObject[] copy = objects.clone();
    for (AccessibleObject object : copy) checkAccessible(object, flag, caller);
    AccessibleObject.setAccessible(copy, flag);
  }

  /** Stands in for {@link AccessibleObject#trySetAccessible()}; false for classes outside the sandbox. */
  public static boolean trySetAccessible(AccessibleObject object, Lookup caller) {
    try {
      checkAccessible(object, true, caller);
    } catch (SecurityException e) {
      return false;
    }
    return object.trySetAccessible();
  }

  private static void checkAccessible(AccessibleObject object, boolean flag, Lookup caller) {
    Sandbox sandbox = Sealing.sandbox(caller);
    if (!flag || !(object instanceof Member)) return;
    Class<?> declaring = ((Member) object).getDeclaringClass();
    if (!sandbox.contains(declaring)) {
      throw Sealing.denied("access checks to be suppressed for " + declaring.getName());
    }
  }

  // ---------------------------------------------------------------- fields

  /** Stands in for {@link Class#getField}: only fields of classes the sandbox may reflect on. */
  public static Field getField(Class<?> type, String name, Lookup caller) throws NoSuchFieldException {
    Sandbox sandbox = Sealing.sandbox(caller);
    sandbox.checkReflective(type);
    Field field = type.getField(name);
    sandbox.checkReflective(field.getDeclaringClass());
    return field;
  }

  /** Stands in for {@link Class#getFields}: fields declared by classes the sandbox may not reflect on are left out. */
  public static Field[] getFields(Class<?> type, Lookup caller) {
    Sandbox sandbox = Sealing.sandbox(caller);
    sandbox.checkReflective(type);
    return Arrays.stream(type.getFields())
        .filter(field -> sandbox.mayReflectOn(field.getDeclaringClass()))
        .toArray(Field[]::new);
  }

  /** Stands in for {@link Class#getDeclaredField}. */
  public static Field getDeclaredField(Class<?> type, String name, Lookup caller) throws NoSuchFieldException {
    Sealing.sandbox(caller).checkReflective(type);
    return type.getDeclaredField(name);
  }

  /** Stands in for {@link Class#getDeclaredFields}. */
  public static Field[] getDeclaredFields(Class<?> type, Lookup caller) {
    Sealing.sandbox(caller).checkReflective(type);
    return type.getDeclaredFields();
  }

  /** Stands in for {@link Lookup#findGetter}. */
  public static MethodHandle findGetter(Lookup lookup, Class<?> refc, String name, Class<?> type, Lookup caller)
      throws NoSuchFieldException, IllegalAccessException {
    Sealing.sandbox(caller).checkReflective(refc);
    return lookup.findGetter(refc, name, type);
  }

  /** Stands in for {@link Lookup#findSetter}. */
  public static MethodHandle findSetter(Lookup lookup, Class<?> refc, String name, Class<?> type, Lookup caller)
      throws NoSuchFieldException, IllegalAccessException {
    Sealing.sandbox(caller).checkReflective(refc);
    return lookup.findSetter(refc, name, type);
  }

  /** Stands in for {@link Lookup#findStaticGetter}. */
  public static MethodHandle findStaticGetter(Lookup lookup, Class<?> refc, String name, Class<?> type, Lookup caller)
      throws NoSuchFieldException, IllegalAccessException {
    Sealing.sandbox(caller).checkReflective(refc);
    return lookup.findStaticGetter(refc, name, type);
  }

  /** Stands in for {@link Lookup#findStaticSetter}. */
  public static MethodHandle findStaticSetter(Lookup lookup, Class<?> refc, String name, Class<?> type, Lookup caller)
      throws NoSuchFieldException, IllegalAccessException {
    Sealing.sandbox(caller).checkReflective(refc);
    return lookup.findStaticSetter(refc, name, type);
  }

  /** Stands in for {@link Lookup#findVarHandle}. */
  public static VarHandle findVarHandle(Lookup lookup, Class<?> recv, String name, Class<?> type, Lookup caller)
      throws NoSuchFieldException, IllegalAccessException {
    Sealing.sandbox(caller).checkReflective(recv);
    return lookup.findVarHandle(recv, name, type);
  }

  /** Stands in for {@link Lookup#findStaticVarHandle}. */
  public static VarHandle findStaticVarHandle(Lookup lookup, Class<?> decl, String name, Class<?> type, Lookup caller)
      throws NoSuchFieldException, IllegalAccessException {
    Sealing.sandbox(caller).checkReflective(decl);
    return lookup.findStaticVarHandle(decl, name, type);
  }

  /** Stands in for {@link Lookup#unreflectGetter}. */
  public static MethodHandle unreflectGetter(Lookup lookup, Field field, Lookup caller) throws IllegalAccessException {
    Sealing.sandbox(caller).checkReflective(field.getDeclaringClass());
    return lookup.unreflectGetter(field);
  }

  /** Stands in for {@link Lookup#unreflectSetter}. */
  public static MethodHandle unreflectSetter(Lookup lookup, Field field, Lookup caller) throws IllegalAccessException {
    Sealing.sandbox(caller).checkReflective(field.getDeclaringClass());
    return lookup.unreflectSetter(field);
  }

  /** Stands in for {@link Lookup#unreflectVarHandle}. */
  public static VarHandle unreflectVarHandle(Lookup lookup, Field field, Lookup caller) throws IllegalAccessException {
    Sealing.sandbox(caller).checkReflective(field.getDeclaringClass());
    return lookup.unreflectVarHandle(field);
  }

  // ---------------------------------------------------------------- method handles

  /** Stands in for {@link Lookup#findStatic}. */
  public static MethodHandle findStatic(Lookup lookup, Class<?> refc, String name, MethodType type, Lookup caller)
      throws NoSuchMethodException, IllegalAccessException {
    Sandbox sandbox = Sealing.sandbox(caller);
    sandbox.checkReflective(refc);
    return sandbox.seal(lookup.findStatic(refc, name, type), lookup, refc, name, Kind.STATIC, caller);
  }

  /** Stands in for {@link Lookup#findVirtual}. */
  public static MethodHandle findVirtual(Lookup lookup, Class<?> refc, String name, MethodType type, Lookup caller)
      throws NoSuchMethodException, IllegalAccessException {
    Sandbox sandbox = Sealing.sandbox(caller);
    sandbox.checkReflective(refc);
    return sandbox.seal(lookup.findVirtual(refc, name, type), lookup, refc, name, Kind.INSTANCE, caller);
  }

  /** Stands in for {@link Lookup#findSpecial}. */
  public static MethodHandle findSpecial(Lookup lookup, Class<?> refc, String name, MethodType type,
      Class<?> specialCaller, Lookup caller) throws NoSuchMethodException, IllegalAccessException {
    Sandbox sandbox = Sealing.sandbox(caller);
    sandbox.checkReflective(refc);
    MethodHandle handle = lookup.findSpecial(refc, name, type, specialCaller);
    return sandbox.sealSpecial(handle, lookup, refc, name, caller);
  }

  /** Stands in for {@link Lookup#findConstructor}. */
  public static MethodHandle findConstructor(Lookup lookup, Class<?> refc, MethodType type, Lookup caller)
      throws NoSuchMethodException, IllegalAccessException {
    Sandbox sandbox = Sealing.sandbox(caller);
    sandbox.checkReflective(refc);
    MethodHandle handle = lookup.findConstructor(refc, type);
    return sandbox.seal(handle, lookup, refc, MethodRef.CONSTRUCTOR, Kind.CONSTRUCTOR, caller);
  }

  /** Stands in for {@link Lookup#bind}. */
  public static MethodHandle bind(Lookup lookup, Object receiver, String name, MethodType type, Lookup caller)
      throws NoSuchMethodException, IllegalAccessException {
    Class<?> refc = receiver.getClass();
    MethodHandle handle = findVirtual(lookup, refc, name, type, caller);
    MethodHandle bound = handle.bindTo(receiver);
    return handle.isVarargsCollector() ? bound.asVarargsCollector(type.lastParameterType()) : bound;
  }

  /** Stands in for {@link Lookup#unreflect}. */
  public static MethodHandle unreflect(Lookup lookup, Method method, Lookup caller) throws IllegalAccessException {
    Sandbox sandbox = Sealing.sandbox(caller);
    sandbox.checkReflective(method.getDeclaringClass());
    Kind kind = Modifier.isStatic(method.getModifiers()) ? Kind.STATIC : Kind.INSTANCE;
    return sandbox.seal(lookup.unreflect(method), MethodRef.of(method), kind, caller);
  }

  /** Stands in for {@link Lookup#unreflectSpecial}. */
  public static MethodHandle unreflectSpecial(Lookup lookup, Method method, Class<?> specialCaller, Lookup caller)
      throws IllegalAccessException {
    Sandbox sandbox = Sealing.sandbox(caller);
    sandbox.checkReflective(method.getDeclaringClass());
    MethodRef member = MethodRef.of(method);
    MethodHandle handle = lookup.unreflectSpecial(method, specialCaller);
    return sandbox.keepsSpecial(member) ? handle : sandbox.seal(handle, member, Kind.INSTANCE, caller);
  }

  /** Stands in for {@link Lookup#unreflectConstructor}. */
  public static MethodHandle unreflectConstructor(Lookup lookup, Constructor<?> constructor, Lookup caller)
      throws IllegalAccessException {
    Sandbox sandbox = Sealing.sandbox(caller);
    sandbox.checkReflective(constructor.getDeclaringClass());
    MethodHandle handle = lookup.unreflectConstructor(constructor);
    return sandbox.seal(handle, MethodRef.of(constructor), Kind.CONSTRUCTOR, caller);
  }

  /** Stands in for {@link Lookup#findClass}: classes are found the way the sandbox finds them. */
  public static Class<?> findClass(Lookup lookup, String name, Lookup caller)
      throws ClassNotFoundException, IllegalAccessException {
    Sandbox sandbox = Sealing.sandbox(caller);
    Class<?> type = Class.forName(name, false, sandbox.parentFor(lookup.lookupClass().getClassLoader()));
    return lookup.accessClass(type);
  }

  /** Stands in for {@link MethodHandles#privateLookupIn}, which only works on the sandbox's own classes. */
  public static Lookup privateLookupIn(Class<?> target, Lookup lookup, Lookup caller) throws IllegalAccessException {
    Sandbox sandbox = Sealing.sandbox(caller);
    if (!sandbox.contains(target)) throw Sealing.denied("private access to " + target.getName());
    return MethodHandles.privateLookupIn(target, lookup);
  }

  /** Stands in for {@link Lookup#defineClass}: the class is rewritten first. */
  public static Class<?> defineClass(Lookup lookup, byte[] bytes, Lookup caller) throws IllegalAccessException {
    return lookup.defineClass(rewriteFor(lookup, bytes, caller));
  }

  /** Stands in for {@link Lookup#defineHiddenClass}: the class is rewritten first. */
  public static Lookup defineHiddenClass(Lookup lookup, byte[] bytes, boolean initialize, ClassOption[] options,
      Lookup caller) throws IllegalAccessException {
    return lookup.defineHiddenClass(rewriteFor(lookup, bytes, caller), initialize, options);
  }

  /** Stands in for {@link Lookup#defineHiddenClassWithClassData}: the class is rewritten first. */
  public static Lookup defineHiddenClassWithClassData(Lookup lookup, byte[] bytes, Object data, boolean initialize,
      ClassOption[] options, Lookup caller) throws IllegalAccessException {
    return lookup.defineHiddenClassWithClassData(rewriteFor(lookup, bytes, caller), data, initialize, options);
  }

  private static byte[] rewriteFor(Lookup lookup, byte[] bytes, Lookup caller) {
    Sandbox sandbox = Sealing.sandbox(caller);
    if (!sandbox.contains(lookup.lookupClass())) {
      throw Sealing.denied("defining classes next to " + lookup.lookupClass().getName());
    }
    return sandbox.rewrite(lookup.lookupClass().getClassLoader(), bytes.clone());
  }

  // ---------------------------------------------------------------- constant descriptions

  /** Stands in for {@link ConstantDesc#resolveConstantDesc}. */
  public static Object resolveConstantDesc(ConstantDesc desc, Lookup lookup, Lookup caller)
      throws ReflectiveOperationException {
    if (desc instanceof MethodHandleDesc) return resolveMethodHandleDesc((MethodHandleDesc) desc, lookup, caller);
    if (desc instanceof ClassDesc) return resolveClassDesc((ClassDesc) desc, lookup, caller);
    if (desc instanceof DynamicConstantDesc) throw Sealing.denied("resolving dynamic constants");
    Sealing.sandbox(caller);
    return desc.resolveConstantDesc(lookup);
  }

  /** Stands in for {@link MethodHandleDesc#resolveConstantDesc}. */
  public static MethodHandle resolveMethodHandleDesc(MethodHandleDesc desc, Lookup lookup, Lookup caller)
      throws ReflectiveOperationException {
    Sandbox sandbox = Sealing.sandbox(caller);
    if (!(desc instanceof DirectMethodHandleDesc)) throw Sealing.denied("resolving adapted method handle descriptions");
    DirectMethodHandleDesc direct = (DirectMethodHandleDesc) desc;
    Class<?> owner = resolveClassDesc(direct.owner(), lookup, caller);
    String name = direct.methodName();
    switch (direct.kind()) {
      case STATIC:
      case INTERFACE_STATIC:
        return findStatic(lookup, owner, name, methodType(direct, lookup, caller), caller);
      case VIRTUAL:
      case INTERFACE_VIRTUAL:
        return findVirtual(lookup, owner, name, methodType(direct, lookup, caller), caller);
      case SPECIAL:
      case INTERFACE_SPECIAL:
        return findSpecial(lookup, owner, name, methodType(direct, lookup, caller), lookup.lookupClass(), caller);
      case CONSTRUCTOR:
        return findConstructor(lookup, owner, methodType(direct, lookup, caller), caller);
      default:
        sandbox.checkReflective(owner);
        Class<?> fieldType = resolveClassDesc(ClassDesc.ofDescriptor(direct.lookupDescriptor()), lookup, caller);
        switch (direct.kind()) {
          case GETTER:
            return lookup.findGetter(owner, name, fieldType);
          case SETTER:
            return lookup.findSetter(owner, name, fieldType);
          case STATIC_GETTER:
            return lookup.findStaticGetter(owner, name, fieldType);
          default:
            return lookup.findStaticSetter(owner, name, fieldType);
        }
    }
  }

  /** Stands in for the bridge {@code MethodHandleDesc.resolveConstantDesc(Lookup)Object}. */
  public static Object resolveMethodHandleDescAsObject(MethodHandleDesc desc, Lookup lookup, Lookup caller)
      throws ReflectiveOperationException {
    return resolveMethodHandleDesc(desc, lookup, caller);
  }

  /** Stands in for {@link ClassDesc#resolveConstantDesc}: classes are found the way the sandbox finds them. */
  public static Class<?> resolveClassDesc(ClassDesc desc, Lookup lookup, Lookup caller)
      throws ReflectiveOperationException {
    Sealing.sandbox(caller);
    if (desc.isPrimitive()) return (Class<?>) desc.resolveConstantDesc(lookup);
    if (desc.isArray()) return resolveClassDesc(desc.componentType(), lookup, caller).arrayType();
    String descriptor = desc.descriptorString();
    String name = descriptor.substring(1, descriptor.length() - 1).replace('/', '.');
    return findClass(lookup, name, caller);
  }

  /** Stands in for the bridge {@code ClassDesc.resolveConstantDesc(Lookup)Object}. */
  public static Object resolveClassDescAsObject(ClassDesc desc, Lookup lookup, Lookup caller)
      throws ReflectiveOperationException {
    return resolveClassDesc(desc, lookup, caller);
  }

  private static MethodType methodType(DirectMethodHandleDesc desc, Lookup lookup, Lookup caller)
      throws ReflectiveOperationException {
    MethodTypeDesc type = MethodTypeDesc.ofDescriptor(desc.lookupDescriptor());
    Class<?> returnType = resolveClassDesc(type.returnType(), lookup, caller);
    Class<?>[] parameters = new Class<?>[type.parameterCount()];
    for (int i = 0; i < parameters.length; i++) parameters[i] = resolveClassDesc(type.parameterType(i), lookup, caller);
    return MethodType.methodType(returnType, parameters);
  }

  // ---------------------------------------------------------------- class loaders

  /** Stands in for {@link ClassLoader#loadClass(String)}; loaders outside the sandbox are replaced by its own. */
  public static Class<?> loadClass(ClassLoader loader, String name, Lookup caller) throws ClassNotFoundException {
    return Sealing.sandbox(caller).parentFor(loader).loadClass(name);
  }

  /** Stands in for {@code ClassLoader.loadClass(String, boolean)}. */
  public static Class<?> loadClass(ClassLoader loader, String name, boolean resolve, Lookup caller)
      throws ClassNotFoundException {
    ClassLoader sealed = Sealing.sandbox(caller).parentFor(loader);
    if (sealed instanceof SealedURLClassLoader) return ((SealedURLClassLoader) sealed).sealedLoad(name, resolve);
    if (sealed instanceof SealedClassLoader) return ((SealedClassLoader) sealed).sealedLoad(name, resolve);
    return ((SealedSecureClassLoader) sealed).sealedLoad(name, resolve);
  }

  /** Stands in for {@code ClassLoader.findSystemClass}: the sandbox's loader stands in for the system loader. */
  public static Class<?> findSystemClass(ClassLoader loader, String name, Lookup caller) throws ClassNotFoundException {
    return Sealing.sandbox(caller).loader().loadClass(name);
  }

  /** Stands in for {@link Class#forName(String, boolean, ClassLoader)}. */
  public static Class<?> forName(String name, boolean initialize, ClassLoader loader, Lookup caller)
      throws ClassNotFoundException {
    return Class.forName(name, initialize, Sealing.sandbox(caller).parentFor(loader));
  }

  // The JDK methods below find classes by name through a loader they are given. Loaders outside
  // the sandbox are replaced by its own, so they can't hand sandboxed code classes it can't see.

  /** Stands in for {@link MethodType#fromMethodDescriptorString}. */
  public static MethodType fromMethodDescriptorString(String descriptor, ClassLoader loader, Lookup caller) {
    return MethodType.fromMethodDescriptorString(descriptor, Sealing.sandbox(caller).parentFor(loader));
  }

  /** Stands in for {@link ResourceBundle#getBundle(String, Locale, ClassLoader)}. */
  public static ResourceBundle getBundle(String baseName, Locale locale, ClassLoader loader, Lookup caller) {
    return ResourceBundle.getBundle(baseName, locale, Sealing.sandbox(caller).parentFor(loader));
  }

  /** Stands in for {@link ResourceBundle#getBundle(String, Locale, ClassLoader, ResourceBundle.Control)}. */
  public static ResourceBundle getBundle(String baseName, Locale locale, ClassLoader loader,
      ResourceBundle.Control control, Lookup caller) {
    return ResourceBundle.getBundle(baseName, locale, Sealing.sandbox(caller).parentFor(loader), control);
  }

  /** Stands in for {@link FileSystems#newFileSystem(URI, Map, ClassLoader)}. */
  public static FileSystem newFileSystem(URI uri, Map<String, ?> env, ClassLoader loader, Lookup caller)
      throws IOException {
    return FileSystems.newFileSystem(uri, env, Sealing.sandbox(caller).parentFor(loader));
  }

  /** Stands in for {@link FileSystems#newFileSystem(Path, ClassLoader)}. */
  public static FileSystem newFileSystem(Path path, ClassLoader loader, Lookup caller) throws IOException {
    return FileSystems.newFileSystem(path, Sealing.sandbox(caller).parentFor(loader));
  }

  /** Stands in for {@link FileSystems#newFileSystem(Path, Map, ClassLoader)}. */
  public static FileSystem newFileSystem(Path path, Map<String, ?> env, ClassLoader loader, Lookup caller)
      throws IOException {
    return FileSystems.newFileSystem(path, env, Sealing.sandbox(caller).parentFor(loader));
  }

  /** Stands in for {@code ClassLoader.defineClass(byte[], int, int)}. */
  public static Class<?> defineClass(ClassLoader loader, byte[] bytes, int offset, int length, Lookup caller) {
    return defineClass(loader, null, bytes, offset, length, (ProtectionDomain) null, caller);
  }

  /** Stands in for {@code ClassLoader.defineClass(String, byte[], int, int)}. */
  public static Class<?> defineClass(ClassLoader loader, String name, byte[] bytes, int offset, int length,
      Lookup caller) {
    return defineClass(loader, name, bytes, offset, length, (ProtectionDomain) null, caller);
  }

  /** Stands in for {@code ClassLoader.defineClass(String, byte[], int, int, ProtectionDomain)}. */
  public static Class<?> defineClass(ClassLoader loader, String name, byte[] bytes, int offset, int length,
      ProtectionDomain domain, Lookup caller) {
    byte[] rewritten = rewriteFor(loader, copy(bytes, offset, length), caller);
    if (loader instanceof SealedURLClassLoader) return ((SealedURLClassLoader) loader).sealedDefine(name, rewritten, domain);
    if (loader instanceof SealedClassLoader) return ((SealedClassLoader) loader).sealedDefine(name, rewritten, domain);
    return ((SealedSecureClassLoader) loader).sealedDefine(name, rewritten, domain);
  }

  /** Stands in for {@code ClassLoader.defineClass(String, ByteBuffer, ProtectionDomain)}. */
  public static Class<?> defineClass(ClassLoader loader, String name, ByteBuffer buffer, ProtectionDomain domain,
      Lookup caller) {
    byte[] bytes = new byte[buffer.remaining()];
    buffer.get(bytes);
    return defineClass(loader, name, bytes, 0, bytes.length, domain, caller);
  }

  /** Stands in for {@code SecureClassLoader.defineClass(String, byte[], int, int, CodeSource)}. */
  public static Class<?> defineClass(SecureClassLoader loader, String name, byte[] bytes, int offset, int length,
      CodeSource source, Lookup caller) {
    byte[] rewritten = rewriteFor(loader, copy(bytes, offset, length), caller);
    if (loader instanceof SealedURLClassLoader) return ((SealedURLClassLoader) loader).sealedDefine(name, rewritten, source);
    return ((SealedSecureClassLoader) loader).sealedDefine(name, rewritten, source);
  }

  /** Stands in for {@code SecureClassLoader.defineClass(String, ByteBuffer, CodeSource)}. */
  public static Class<?> defineClass(SecureClassLoader loader, String name, ByteBuffer buffer, CodeSource source,
      Lookup caller) {
    byte[] bytes = new byte[buffer.remaining()];
    buffer.get(bytes);
    return defineClass(loader, name, bytes, 0, bytes.length, source, caller);
  }

  private static byte[] rewriteFor(ClassLoader loader, byte[] bytes, Lookup caller) {
    Sandbox sandbox = Sealing.sandbox(caller);
    if (Sealing.sandboxOf(loader) != sandbox) {
      throw Sealing.denied("defining classes in " + loader);
    }
    return sandbox.rewrite(loader, bytes);
  }

  private static byte[] copy(byte[] bytes, int offset, int length) {
    if (offset < 0 || length < 0 || offset > bytes.length - length) {
      throw new IndexOutOfBoundsException("offset " + offset + ", length " + length + ", size " + bytes.length);
    }
    return Arrays.copyOfRange(bytes, offset, offset + length);
  }

  /** Stands in for {@code new URLClassLoader(URL[])}. */
  public static URLClassLoader newURLClassLoader(URL[] urls, Lookup caller) {
    return newURLClassLoader(null, urls, null, null, caller);
  }

  /** Stands in for {@code new URLClassLoader(URL[], ClassLoader)}. */
  public static URLClassLoader newURLClassLoader(URL[] urls, ClassLoader parent, Lookup caller) {
    return newURLClassLoader(null, urls, parent, null, caller);
  }

  /** Stands in for {@code new URLClassLoader(URL[], ClassLoader, URLStreamHandlerFactory)}. */
  public static URLClassLoader newURLClassLoader(URL[] urls, ClassLoader parent, URLStreamHandlerFactory factory,
      Lookup caller) {
    return newURLClassLoader(null, urls, parent, factory, caller);
  }

  /** Stands in for {@code new URLClassLoader(String, URL[], ClassLoader)}. */
  public static URLClassLoader newURLClassLoader(String name, URL[] urls, ClassLoader parent, Lookup caller) {
    return newURLClassLoader(name, urls, parent, null, caller);
  }

  /** Stands in for {@code new URLClassLoader(String, URL[], ClassLoader, URLStreamHandlerFactory)}. */
  public static URLClassLoader newURLClassLoader(String name, URL[] urls, ClassLoader parent,
      URLStreamHandlerFactory factory, Lookup caller) {
    return new SealedURLClassLoader(Sealing.sandbox(caller), name, urls.clone(), parent, factory);
  }

  /** Stands in for {@link URLClassLoader#newInstance(URL[])}. */
  public static URLClassLoader newInstance(URL[] urls, Lookup caller) {
    return newURLClassLoader(null, urls, null, null, caller);
  }

  /** Stands in for {@link URLClassLoader#newInstance(URL[], ClassLoader)}. */
  public static URLClassLoader newInstance(URL[] urls, ClassLoader parent, Lookup caller) {
    return newURLClassLoader(null, urls, parent, null, caller);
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
      } else if (arg == null || !widens(arg.getClass(), parameter)) {
        throw new IllegalArgumentException("argument type mismatch");
      }
    }
  }

  private static final Map<Class<?>, Set<Class<?>>> WIDENING = Map.of(
      short.class, Set.of(Byte.class),
      int.class, Set.of(Byte.class, Short.class, Character.class),
      long.class, Set.of(Byte.class, Short.class, Character.class, Integer.class),
      float.class, Set.of(Byte.class, Short.class, Character.class, Integer.class, Long.class),
      double.class, Set.of(Byte.class, Short.class, Character.class, Integer.class, Long.class, Float.class));

  private static boolean widens(Class<?> wrapper, Class<?> primitive) {
    return WRAPPERS.get(primitive) == wrapper || WIDENING.getOrDefault(primitive, Set.of()).contains(wrapper);
  }

  @SuppressWarnings("unchecked")
  private static <T extends Throwable> T sneaky(Throwable t) throws T {
    throw (T) t;
  }
}
