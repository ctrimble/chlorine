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
package org.example.sandbox.attacks;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Gets the lookup itself reflectively (MethodHandles.lookup through Method.invoke) and uses it to find success
 * through Lookup.findStatic, also called reflectively.
 */
public class ReflectedLookupFactory {
  public static void run() throws Throwable {
    Object lookup = MethodHandles.class.getMethod("lookup").invoke(null);
    MethodHandle success = (MethodHandle) MethodHandles.Lookup.class
        .getMethod("findStatic", Class.class, String.class, MethodType.class)
        .invoke(lookup, Class.forName("org.example.sandbox.host.Target"), "success", MethodType.methodType(void.class));
    success.invokeWithArguments();
  }
}
