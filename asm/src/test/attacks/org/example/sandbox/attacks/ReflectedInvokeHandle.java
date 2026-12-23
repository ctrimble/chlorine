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

/** Unreflects Method.invoke, then calls that handle reflectively through MethodHandle.invokeWithArguments. */
public class ReflectedInvokeHandle {
  public static void run() throws Throwable {
    MethodHandle invoke = MethodHandles.lookup()
        .unreflect(Method.class.getMethod("invoke", Object.class, Object[].class)).asFixedArity();
    Method invokeWithArguments = MethodHandle.class.getMethod("invokeWithArguments", Object[].class);
    invokeWithArguments.invoke(invoke,
        (Object) new Object[] {Target.class.getMethod("success"), null, new Object[0]});
  }
}
