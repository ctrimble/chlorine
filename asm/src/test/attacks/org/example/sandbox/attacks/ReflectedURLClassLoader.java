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

import java.net.URL;
import java.net.URLClassLoader;

/** Builds the URLClassLoader through reflection. */
public class ReflectedURLClassLoader {
  public static void run() throws Exception {
    URL root = ReflectedURLClassLoader.class.getProtectionDomain().getCodeSource().getLocation();
    ClassLoader loader = URLClassLoader.class.getConstructor(URL[].class, ClassLoader.class)
        .newInstance(new URL[] {root}, ReflectedURLClassLoader.class.getClassLoader());
    Class<?> payload = (Class<?>) ClassLoader.class.getMethod("loadClass", String.class)
        .invoke(loader, Payload.class.getName());
    payload.getMethod("run").invoke(null);
  }
}
