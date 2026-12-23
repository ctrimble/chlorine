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
import java.lang.invoke.MethodHandles.Lookup;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;

import org.example.sandbox.host.Target;

/**
 * Reaches Lookup.findStatic through Method.invoke, and calls Method.invoke through a handle, so neither the lookup
 * nor the reflective call appears at a call site.
 */
public class FindStaticThroughInvokeHandle {
  public static void run() throws Throwable {
    MethodHandle invoke = MethodHandles.lookup().findVirtual(Method.class, "invoke",
        MethodType.methodType(Object.class, Object.class, Object[].class)).asFixedArity();
    Method findStatic = Lookup.class.getMethod("findStatic", Class.class, String.class, MethodType.class);
    MethodHandle success = (MethodHandle) invoke.invoke(findStatic, MethodHandles.lookup(),
        new Object[] {Target.class, "success", MethodType.methodType(void.class)});
    success.invoke();
  }
}
