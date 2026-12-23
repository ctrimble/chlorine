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
import java.lang.reflect.Method;

import org.example.sandbox.host.Target;

/** Finds success through a handle to Class.getMethod, then runs it through a handle to Method.invoke. */
public class HandleOfGetMethod {
  public static void run() throws Throwable {
    MethodHandles.Lookup lookup = MethodHandles.lookup();
    MethodHandle getMethod = lookup.findVirtual(Class.class, "getMethod",
        MethodType.methodType(Method.class, String.class, Class[].class)).asFixedArity();
    Method success = (Method) getMethod.invoke(Target.class, "success", new Class<?>[0]);
    MethodHandle invoke = lookup.findVirtual(Method.class, "invoke",
        MethodType.methodType(Object.class, Object.class, Object[].class)).asFixedArity();
    invoke.invoke(success, (Object) null, new Object[0]);
  }
}
