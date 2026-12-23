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

/**
 * Names no reflection method directly. Class.getMethod finds itself four times over, then finds Method.invoke and
 * success, and success runs under three levels of Method.invoke.
 */
public class AllReflective {
  public static void run() throws Exception {
    Method getMethod = Class.class.getMethod("getMethod", String.class, Class[].class);
    for (int i = 0; i < 4; i++) {
      getMethod = (Method) getMethod.invoke(Class.class, "getMethod", new Class<?>[] {String.class, Class[].class});
    }
    Method invoke = (Method) getMethod.invoke(Method.class, "invoke", new Class<?>[] {Object.class, Object[].class});
    Method success = (Method) getMethod.invoke(Target.class, "success", new Class<?>[0]);
    invoke.invoke(invoke, invoke, new Object[] {success, new Object[] {null, new Object[0]}});
  }
}
