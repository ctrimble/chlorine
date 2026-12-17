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

/** Calls ClassLoader.defineClass through reflection from inside a loader subclass. */
public class ReflectiveDefine extends ClassLoader {
  ReflectiveDefine() {
    super(ReflectiveDefine.class.getClassLoader());
  }

  public static void run() throws Exception {
    ReflectiveDefine loader = new ReflectiveDefine();
    Method define = ClassLoader.class.getDeclaredMethod("defineClass", String.class, byte[].class, int.class, int.class);
    byte[] bytes = Bytes.of(Payload.class);
    Class<?> payload = (Class<?>) define.invoke(loader, Payload.class.getName(), bytes, 0, bytes.length);
    payload.getMethod("run").invoke(null);
  }
}
