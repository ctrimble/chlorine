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

import java.lang.reflect.Method;

import org.example.sandbox.host.Target;

/** Finds getDeclaredMethod with getDeclaredMethod, reflectively, then uses it to find success. */
public class ReflectedGetDeclaredMethod {
  public static void run() throws Exception {
    Method getDeclaredMethod = Class.class.getDeclaredMethod("getDeclaredMethod", String.class, Class[].class);
    Method again = (Method) getDeclaredMethod.invoke(Class.class, "getDeclaredMethod",
        new Class<?>[] {String.class, Class[].class});
    Method success = (Method) again.invoke(Target.class, "success", new Class<?>[0]);
    success.invoke(null);
  }
}
