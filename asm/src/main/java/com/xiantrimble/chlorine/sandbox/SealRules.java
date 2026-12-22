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

import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDesc;
import java.lang.constant.DynamicCallSiteDesc;
import java.lang.constant.DynamicConstantDesc;
import java.lang.constant.MethodHandleDesc;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodHandles.Lookup;
import java.lang.invoke.MethodHandles.Lookup.ClassOption;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.lang.reflect.AccessibleObject;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.net.URLStreamHandlerFactory;
import java.nio.ByteBuffer;
import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.security.CodeSource;
import java.security.ProtectionDomain;
import java.security.SecureClassLoader;
import java.util.Locale;
import java.util.Map;
import java.util.ResourceBundle;
import java.util.ServiceLoader;
import java.util.spi.ToolProvider;

import com.xiantrimble.chlorine.rewrite.MethodRef;
import com.xiantrimble.chlorine.rewrite.RuleSet;

/**
 * The sandbox's own rules: every JDK way of loading, defining, reflecting on or looking up code
 * goes through {@link Seal}, class loaders written in the sandbox are rebased onto the sealed
 * loaders, and the ways of running code the rules can't see are denied.
 */
final class SealRules {
  private SealRules() {}

  private static final String CHLORINE = "com/xiantrimble/chlorine/";

  static final RuleSet RULES = build();

  private static RuleSet build() {
    try {
      RuleSet.Builder rules = RuleSet.builder();

      // reflection
      seal(rules, Method.class.getMethod("invoke", Object.class, Object[].class),
          "invoke", Method.class, Object.class, Object[].class);
      seal(rules, Constructor.class.getMethod("newInstance", Object[].class),
          "newInstance", Constructor.class, Object[].class);
      seal(rules, Class.class.getMethod("newInstance"), "newInstance", Class.class);
      seal(rules, InvocationHandler.class.getMethod("invokeDefault", Object.class, Method.class, Object[].class),
          "invokeDefault", Object.class, Method.class, Object[].class);
      seal(rules, AccessibleObject.class.getMethod("setAccessible", boolean.class),
          "setAccessible", AccessibleObject.class, boolean.class);
      seal(rules, Method.class.getMethod("setAccessible", boolean.class),
          "setAccessible", Method.class, boolean.class);
      seal(rules, Constructor.class.getMethod("setAccessible", boolean.class),
          "setAccessible", Constructor.class, boolean.class);
      seal(rules, Field.class.getMethod("setAccessible", boolean.class), "setAccessible", Field.class, boolean.class);
      seal(rules, AccessibleObject.class.getMethod("setAccessible", AccessibleObject[].class, boolean.class),
          "setAccessible", AccessibleObject[].class, boolean.class);
      seal(rules, AccessibleObject.class.getMethod("trySetAccessible"), "trySetAccessible", AccessibleObject.class);

      // fields: only of classes the sandbox may reflect on
      seal(rules, Class.class.getMethod("getField", String.class), "getField", Class.class, String.class);
      seal(rules, Class.class.getMethod("getFields"), "getFields", Class.class);
      seal(rules, Class.class.getMethod("getDeclaredField", String.class), "getDeclaredField", Class.class, String.class);
      seal(rules, Class.class.getMethod("getDeclaredFields"), "getDeclaredFields", Class.class);
      for (String name : new String[] {"findGetter", "findSetter", "findStaticGetter", "findStaticSetter",
          "findVarHandle", "findStaticVarHandle"}) {
        seal(rules, Lookup.class.getMethod(name, Class.class, String.class, Class.class),
            name, Lookup.class, Class.class, String.class, Class.class);
      }
      for (String name : new String[] {"unreflectGetter", "unreflectSetter", "unreflectVarHandle"}) {
        seal(rules, Lookup.class.getMethod(name, Field.class), name, Lookup.class, Field.class);
      }

      // method handles
      seal(rules, Lookup.class.getMethod("findStatic", Class.class, String.class, MethodType.class),
          "findStatic", Lookup.class, Class.class, String.class, MethodType.class);
      seal(rules, Lookup.class.getMethod("findVirtual", Class.class, String.class, MethodType.class),
          "findVirtual", Lookup.class, Class.class, String.class, MethodType.class);
      seal(rules, Lookup.class.getMethod("findSpecial", Class.class, String.class, MethodType.class, Class.class),
          "findSpecial", Lookup.class, Class.class, String.class, MethodType.class, Class.class);
      seal(rules, Lookup.class.getMethod("findConstructor", Class.class, MethodType.class),
          "findConstructor", Lookup.class, Class.class, MethodType.class);
      seal(rules, Lookup.class.getMethod("bind", Object.class, String.class, MethodType.class),
          "bind", Lookup.class, Object.class, String.class, MethodType.class);
      seal(rules, Lookup.class.getMethod("unreflect", Method.class), "unreflect", Lookup.class, Method.class);
      seal(rules, Lookup.class.getMethod("unreflectSpecial", Method.class, Class.class),
          "unreflectSpecial", Lookup.class, Method.class, Class.class);
      seal(rules, Lookup.class.getMethod("unreflectConstructor", Constructor.class),
          "unreflectConstructor", Lookup.class, Constructor.class);
      seal(rules, Lookup.class.getMethod("findClass", String.class), "findClass", Lookup.class, String.class);
      seal(rules, MethodHandles.class.getMethod("privateLookupIn", Class.class, Lookup.class),
          "privateLookupIn", Class.class, Lookup.class);
      seal(rules, Lookup.class.getMethod("defineClass", byte[].class), "defineClass", Lookup.class, byte[].class);
      seal(rules, Lookup.class.getMethod("defineHiddenClass", byte[].class, boolean.class, ClassOption[].class),
          "defineHiddenClass", Lookup.class, byte[].class, boolean.class, ClassOption[].class);
      seal(rules, Lookup.class.getMethod("defineHiddenClassWithClassData", byte[].class, Object.class, boolean.class,
          ClassOption[].class), "defineHiddenClassWithClassData", Lookup.class, byte[].class, Object.class,
          boolean.class, ClassOption[].class);

      // constant descriptions resolve to classes and method handles
      seal(rules, ConstantDesc.class.getMethod("resolveConstantDesc", Lookup.class),
          "resolveConstantDesc", ConstantDesc.class, Lookup.class);
      for (Method method : MethodHandleDesc.class.getDeclaredMethods()) {
        if (method.getName().equals("resolveConstantDesc")) {
          seal(rules, method, method.getReturnType() == Object.class
              ? "resolveMethodHandleDescAsObject" : "resolveMethodHandleDesc", MethodHandleDesc.class, Lookup.class);
        }
      }
      for (Method method : ClassDesc.class.getDeclaredMethods()) {
        if (method.getName().equals("resolveConstantDesc")) {
          seal(rules, method, method.getReturnType() == Object.class
              ? "resolveClassDescAsObject" : "resolveClassDesc", ClassDesc.class, Lookup.class);
        }
      }
      denyAll(rules, DynamicConstantDesc.class, "resolveConstantDesc");
      denyAll(rules, Enum.EnumDesc.class, "resolveConstantDesc");
      denyAll(rules, VarHandle.VarHandleDesc.class, "resolveConstantDesc");
      denyAll(rules, DynamicCallSiteDesc.class, "resolveCallSiteDesc");

      // class loaders
      seal(rules, ClassLoader.class.getMethod("loadClass", String.class), "loadClass", ClassLoader.class, String.class);
      seal(rules, ClassLoader.class.getDeclaredMethod("loadClass", String.class, boolean.class),
          "loadClass", ClassLoader.class, String.class, boolean.class);
      // A super.loadClass call can only come from a sealed loader, and its own loadClass is safe.
      rules.keepSuperCalls(MethodRef.of(ClassLoader.class, "loadClass", "(Ljava/lang/String;)Ljava/lang/Class;"));
      rules.keepSuperCalls(MethodRef.of(ClassLoader.class, "loadClass", "(Ljava/lang/String;Z)Ljava/lang/Class;"));
      seal(rules, ClassLoader.class.getDeclaredMethod("findSystemClass", String.class),
          "findSystemClass", ClassLoader.class, String.class);
      seal(rules, Class.class.getMethod("forName", String.class, boolean.class, ClassLoader.class),
          "forName", String.class, boolean.class, ClassLoader.class);
      rules.deny(Class.class.getMethod("forName", Module.class, String.class));
      // JDK methods that find classes by name through a loader they're given
      seal(rules, MethodType.class.getMethod("fromMethodDescriptorString", String.class, ClassLoader.class),
          "fromMethodDescriptorString", String.class, ClassLoader.class);
      seal(rules, ResourceBundle.class.getMethod("getBundle", String.class, Locale.class, ClassLoader.class),
          "getBundle", String.class, Locale.class, ClassLoader.class);
      seal(rules, ResourceBundle.class.getMethod("getBundle", String.class, Locale.class, ClassLoader.class,
          ResourceBundle.Control.class), "getBundle", String.class, Locale.class, ClassLoader.class,
          ResourceBundle.Control.class);
      seal(rules, FileSystems.class.getMethod("newFileSystem", URI.class, Map.class, ClassLoader.class),
          "newFileSystem", URI.class, Map.class, ClassLoader.class);
      seal(rules, FileSystems.class.getMethod("newFileSystem", Path.class, ClassLoader.class),
          "newFileSystem", Path.class, ClassLoader.class);
      seal(rules, FileSystems.class.getMethod("newFileSystem", Path.class, Map.class, ClassLoader.class),
          "newFileSystem", Path.class, Map.class, ClassLoader.class);
      seal(rules, ClassLoader.class.getDeclaredMethod("defineClass", byte[].class, int.class, int.class),
          "defineClass", ClassLoader.class, byte[].class, int.class, int.class);
      seal(rules, ClassLoader.class.getDeclaredMethod("defineClass", String.class, byte[].class, int.class, int.class),
          "defineClass", ClassLoader.class, String.class, byte[].class, int.class, int.class);
      seal(rules, ClassLoader.class.getDeclaredMethod("defineClass", String.class, byte[].class, int.class, int.class,
          ProtectionDomain.class), "defineClass", ClassLoader.class, String.class, byte[].class, int.class, int.class,
          ProtectionDomain.class);
      seal(rules, ClassLoader.class.getDeclaredMethod("defineClass", String.class, ByteBuffer.class,
          ProtectionDomain.class), "defineClass", ClassLoader.class, String.class, ByteBuffer.class,
          ProtectionDomain.class);
      seal(rules, SecureClassLoader.class.getDeclaredMethod("defineClass", String.class, byte[].class, int.class,
          int.class, CodeSource.class), "defineClass", SecureClassLoader.class, String.class, byte[].class, int.class,
          int.class, CodeSource.class);
      seal(rules, SecureClassLoader.class.getDeclaredMethod("defineClass", String.class, ByteBuffer.class,
          CodeSource.class), "defineClass", SecureClassLoader.class, String.class, ByteBuffer.class, CodeSource.class);

      rules.redirect(URLClassLoader.class.getConstructor(URL[].class), target("newURLClassLoader", URL[].class));
      rules.redirect(URLClassLoader.class.getConstructor(URL[].class, ClassLoader.class),
          target("newURLClassLoader", URL[].class, ClassLoader.class));
      rules.redirect(URLClassLoader.class.getConstructor(URL[].class, ClassLoader.class, URLStreamHandlerFactory.class),
          target("newURLClassLoader", URL[].class, ClassLoader.class, URLStreamHandlerFactory.class));
      rules.redirect(URLClassLoader.class.getConstructor(String.class, URL[].class, ClassLoader.class),
          target("newURLClassLoader", String.class, URL[].class, ClassLoader.class));
      rules.redirect(URLClassLoader.class.getConstructor(String.class, URL[].class, ClassLoader.class,
          URLStreamHandlerFactory.class), target("newURLClassLoader", String.class, URL[].class, ClassLoader.class,
          URLStreamHandlerFactory.class));
      seal(rules, URLClassLoader.class.getMethod("newInstance", URL[].class), "newInstance", URL[].class);
      seal(rules, URLClassLoader.class.getMethod("newInstance", URL[].class, ClassLoader.class),
          "newInstance", URL[].class, ClassLoader.class);

      rules.rebase("java/lang/ClassLoader", internalName(SealedClassLoader.class));
      rules.rebase("java/security/SecureClassLoader", internalName(SealedSecureClassLoader.class));
      rules.rebase("java/net/URLClassLoader", internalName(SealedURLClassLoader.class));

      // code the rules would never see
      denyAll(rules, ModuleLayer.class, "defineModules", "defineModulesWithOneLoader", "defineModulesWithManyLoaders");
      denyAll(rules, ModuleLayer.Controller.class, "addOpens", "addExports", "enableNativeAccess");
      denyAll(rules, ServiceLoader.class, "load", "loadInstalled");
      denyAll(rules, ToolProvider.class, "findFirst");
      denyAll(rules, System.class, "load", "loadLibrary");
      denyAll(rules, Runtime.class, "load", "loadLibrary", "exec");
      denyAll(rules, ProcessBuilder.class, "start", "startPipeline");

      rules.forbid(CHLORINE);
      return rules.build();
    } catch (ReflectiveOperationException e) {
      throw new ExceptionInInitializerError(e);
    }
  }

  /** Sends calls to {@code member} to the {@link Seal} method with this name and parameters, plus the lookup. */
  private static void seal(RuleSet.Builder rules, Method member, String name, Class<?>... parameters)
      throws NoSuchMethodException {
    rules.redirect(member, target(name, parameters));
  }

  private static Method target(String name, Class<?>... parameters) throws NoSuchMethodException {
    Class<?>[] withLookup = new Class<?>[parameters.length + 1];
    System.arraycopy(parameters, 0, withLookup, 0, parameters.length);
    withLookup[parameters.length] = Lookup.class;
    return Seal.class.getMethod(name, withLookup);
  }

  /** Denies every method with one of these names that {@code type} declares and code outside java.base could call. */
  private static void denyAll(RuleSet.Builder rules, Class<?> type, String... names) {
    for (Method method : type.getDeclaredMethods()) {
      if (method.isSynthetic() && !method.isBridge()) continue;
      int modifiers = method.getModifiers();
      if (!Modifier.isPublic(modifiers) && !Modifier.isProtected(modifiers)) continue;
      for (String name : names) {
        if (method.getName().equals(name)) rules.deny(method);
      }
    }
  }

  private static String internalName(Class<?> type) {
    return type.getName().replace('.', '/');
  }
}
