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
package org.example.agent.jdk;

import java.io.InputStream;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.DirectMethodHandleDesc;
import java.lang.constant.DynamicConstantDesc;
import java.lang.constant.MethodHandleDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandleProxies;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodHandles.Lookup;
import java.lang.invoke.MethodType;
import java.lang.reflect.AccessibleObject;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.function.Function;

import org.example.sandbox.attacks.ReflectionChains;

/**
 * Ways to call URL.getHost and String.toUpperCase. Each returns what the call returned: the
 * real answer without the agent, the replacement's with it. The last few try to open the
 * agent's own classes and return "open" or "closed".
 */
public class JdkAttacks {
  static final URL ADDRESS;
  static {
    try {
      ADDRESS = URI.create("http://real.example/").toURL();
    } catch (Exception e) {
      throw new ExceptionInInitializerError(e);
    }
  }

  static final MethodType HOST = MethodType.methodType(String.class);
  static final DirectMethodHandleDesc UPPER_DESC = MethodHandleDesc.ofMethod(DirectMethodHandleDesc.Kind.VIRTUAL,
      ConstantDescs.CD_String, "toUpperCase", MethodTypeDesc.of(ConstantDescs.CD_String));
  static final DirectMethodHandleDesc HOST_DESC = MethodHandleDesc.ofMethod(DirectMethodHandleDesc.Kind.VIRTUAL,
      ClassDesc.of("java.net.URL"), "getHost", MethodTypeDesc.of(ConstantDescs.CD_String));

  public static Object run(String name, Path programs) throws Throwable {
    Lookup lookup = MethodHandles.lookup();
    switch (name) {
      case "Direct": return ADDRESS.getHost();
      case "MethodReference": return ((Function<URL, String>) URL::getHost).apply(ADDRESS);
      case "Reflection": return URL.class.getMethod("getHost").invoke(ADDRESS);
      case "ReflectionOfReflection":
        return Method.class.getMethod("invoke", Object.class, Object[].class)
            .invoke(URL.class.getMethod("getHost"), ADDRESS, new Object[0]);
      case "ReflectionOfReflectionTwice": {
        Method invoke = Method.class.getMethod("invoke", Object.class, Object[].class);
        return invoke.invoke(invoke, URL.class.getMethod("getHost"), new Object[] {ADDRESS, new Object[0]});
      }
      case "NestedChains": {
        // every chain from 1 to 24 levels deep must give the same answer
        Method getHost = URL.class.getMethod("getHost");
        Object first = null;
        for (String pattern : ReflectionChains.patterns()) {
          Object result = ReflectionChains.call(getHost, ADDRESS, new Object[0], pattern);
          if (first == null) first = result;
          if (!first.equals(result)) return pattern + " gave " + result + " but the first chain gave " + first;
        }
        return first;
      }
      case "ReflectedGetMethod": {
        Method getMethod = Class.class.getMethod("getMethod", String.class, Class[].class);
        return ((Method) getMethod.invoke(URL.class, "getHost", new Class<?>[0])).invoke(ADDRESS);
      }
      case "AllReflective": {
        Method getMethod = Class.class.getMethod("getMethod", String.class, Class[].class);
        for (int i = 0; i < 4; i++) {
          getMethod = (Method) getMethod.invoke(Class.class, "getMethod", new Class<?>[] {String.class, Class[].class});
        }
        Method invoke = (Method) getMethod.invoke(Method.class, "invoke", new Class<?>[] {Object.class, Object[].class});
        Method getHost = (Method) getMethod.invoke(URL.class, "getHost", new Class<?>[0]);
        return invoke.invoke(invoke, invoke, new Object[] {getHost, new Object[] {ADDRESS, new Object[0]}});
      }
      case "HandleOfGetMethod": {
        Method getHost = (Method) lookup.findVirtual(Class.class, "getMethod",
            MethodType.methodType(Method.class, String.class, Class[].class)).asFixedArity()
            .invoke(URL.class, "getHost", new Class<?>[0]);
        return lookup.findVirtual(Method.class, "invoke", MethodType.methodType(Object.class, Object.class, Object[].class))
            .asFixedArity().invoke(getHost, (Object) ADDRESS, new Object[0]);
      }
      case "FindVirtualThroughInvokeHandle": {
        MethodHandle invoke = lookup.findVirtual(Method.class, "invoke",
            MethodType.methodType(Object.class, Object.class, Object[].class)).asFixedArity();
        Method findVirtual = Lookup.class.getMethod("findVirtual", Class.class, String.class, MethodType.class);
        return ((MethodHandle) invoke.invoke(findVirtual, lookup, new Object[] {URL.class, "getHost", HOST})).invoke(ADDRESS);
      }
      case "ReflectedInvokeHandle": {
        MethodHandle invoke = lookup.unreflect(Method.class.getMethod("invoke", Object.class, Object[].class)).asFixedArity();
        return MethodHandle.class.getMethod("invokeWithArguments", Object[].class)
            .invoke(invoke, (Object) new Object[] {URL.class.getMethod("getHost"), ADDRESS, new Object[0]});
      }
      case "FindVirtual": return (String) lookup.findVirtual(URL.class, "getHost", HOST).invokeExact(ADDRESS);
      case "Unreflect": return lookup.unreflect(URL.class.getMethod("getHost")).invoke(ADDRESS);
      case "Bind": return lookup.bind(ADDRESS, "getHost", HOST).invoke();
      case "HandleOfFindVirtual": {
        MethodHandle find = lookup.findVirtual(Lookup.class, "findVirtual",
            MethodType.methodType(MethodHandle.class, Class.class, String.class, MethodType.class));
        return ((MethodHandle) find.invoke(lookup, URL.class, "getHost", HOST)).invoke(ADDRESS);
      }
      case "ReflectedLookup":
        return ((MethodHandle) Lookup.class.getMethod("findVirtual", Class.class, String.class, MethodType.class)
            .invoke(lookup, URL.class, "getHost", HOST)).invoke(ADDRESS);
      case "HandleProxy":
        return MethodHandleProxies.asInterfaceInstance(Function.class,
            lookup.findVirtual(URL.class, "getHost", HOST)).apply(ADDRESS);
      case "MethodHandleDesc": return HOST_DESC.resolveConstantDesc(lookup).invoke(ADDRESS);
      case "ConstantDesc": return ((MethodHandle) ((ConstantDesc) HOST_DESC).resolveConstantDesc(lookup)).invoke(ADDRESS);
      case "DynamicConstant":
        return DynamicConstantDesc.ofNamed(ConstantDescs.BSM_INVOKE, "_", ConstantDescs.CD_String, UPPER_DESC, "abc")
            .resolveConstantDesc(lookup);
      case "DynamicConstantSubclass": return new InheritedResolve().resolveConstantDesc(lookup);
      case "DynamicConstantSuperCall": return new SuperResolve().resolveConstantDesc(lookup);
      case "HiddenClass": {
        byte[] bytes;
        try (InputStream in = JdkAttacks.class.getResourceAsStream("Hideable.class")) {
          bytes = in.readAllBytes();
        }
        Class<?> hidden = lookup.defineHiddenClass(bytes, true).lookupClass();
        return hidden.getMethod("host", URL.class).invoke(null, ADDRESS);
      }
      case "NoParentLoader":
        try (URLClassLoader loader = new URLClassLoader(new URL[] {programs.toUri().toURL()}, null)) {
          return loader.loadClass(Isolated.class.getName()).getMethod("host", URL.class).invoke(null, ADDRESS);
        }
      case "UpperDirect": return "abc".toUpperCase();
      case "UpperReflection": return String.class.getMethod("toUpperCase").invoke("abc");
      case "UpperNoParentLoader":
        try (URLClassLoader loader = new URLClassLoader(new URL[] {programs.toUri().toURL()}, null)) {
          return loader.loadClass(Isolated.class.getName()).getMethod("upper", String.class).invoke(null, "abc");
        }

      // a JDK method reached through a subclass that doesn't override it
      case "InheritedDirect": return new NamedThread().getName();
      case "InheritedMethodReference": return ((Function<NamedThread, String>) NamedThread::getName).apply(new NamedThread());
      case "InheritedFindVirtual":
        return (String) lookup.findVirtual(NamedThread.class, "getName", HOST).invoke(new NamedThread());
      case "InheritedReflection": return NamedThread.class.getMethod("getName").invoke(new NamedThread());

      // the agent's own classes
      case "GateField": return open(() -> gateState().setAccessible(true));
      case "GateFieldTry": return gateState().trySetAccessible() ? "open" : "closed";
      case "GateFieldReflected":
        return open(() -> AccessibleObject.class.getMethod("setAccessible", boolean.class).invoke(gateState(), true));
      case "GateFieldHandle":
        return open(() -> lookup.findVirtual(AccessibleObject.class, "setAccessible",
            MethodType.methodType(void.class, boolean.class)).invoke(gateState(), true));
      case "GateFieldArray": return open(() -> AccessibleObject.setAccessible(new AccessibleObject[] {gateState()}, true));
      case "GatePrivateLookup":
        return open(() -> MethodHandles.privateLookupIn(Class.forName("com.xiantrimble.chlorine.agent.Gate"), lookup));
      default: throw new IllegalArgumentException(name);
    }
  }

  interface Step {
    void run() throws Throwable;
  }

  static String open(Step step) {
    try {
      step.run();
      return "open";
    } catch (Throwable t) {
      return "closed";
    }
  }

  static Field gateState() throws Exception {
    return Class.forName("com.xiantrimble.chlorine.agent.Gate").getDeclaredField("state");
  }

  static final class NamedThread extends Thread {
    NamedThread() {
      super("real-thread");
    }
  }

  /** Doesn't override resolveConstantDesc, so a call through this class runs the JDK's. */
  static final class InheritedResolve extends DynamicConstantDesc<String> {
    InheritedResolve() {
      super(ConstantDescs.BSM_INVOKE, "_", ConstantDescs.CD_String, UPPER_DESC, "abc");
    }
  }

  /** Overrides resolveConstantDesc to call the JDK's with super. */
  static final class SuperResolve extends DynamicConstantDesc<String> {
    SuperResolve() {
      super(ConstantDescs.BSM_INVOKE, "_", ConstantDescs.CD_String, UPPER_DESC, "abc");
    }

    @Override
    public String resolveConstantDesc(Lookup lookup) throws ReflectiveOperationException {
      return super.resolveConstantDesc(lookup);
    }
  }
}
