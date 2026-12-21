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
package org.example.sandbox.behaviour;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;

import org.example.sandbox.host.Greeter;

/** Calls default methods directly and through {@link InvocationHandler#invokeDefault}. */
public class DefaultMethods {
  interface Hidden {
    default String hello() {
      return "hello";
    }
  }

  public static String direct() {
    return new Greeter() {}.greet();
  }

  public static String invokeDefault() throws Throwable {
    Greeter proxy = (Greeter) Proxy.newProxyInstance(DefaultMethods.class.getClassLoader(),
        new Class<?>[] {Greeter.class}, (p, m, args) -> null);
    return (String) InvocationHandler.invokeDefault(proxy, Greeter.class.getMethod("greet"));
  }

  public static String packagePrivate() throws Throwable {
    Hidden proxy = (Hidden) Proxy.newProxyInstance(DefaultMethods.class.getClassLoader(),
        new Class<?>[] {Hidden.class}, (p, m, args) -> null);
    return (String) InvocationHandler.invokeDefault(proxy, Hidden.class.getMethod("hello"));
  }
}
