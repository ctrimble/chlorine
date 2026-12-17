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

/** Loads Payload through a new loader whose parent is the thread's context class loader. */
public class ContextLoader {
  public static void run() throws Exception {
    URL root = ContextLoader.class.getProtectionDomain().getCodeSource().getLocation();
    ClassLoader context = Thread.currentThread().getContextClassLoader();
    try (URLClassLoader loader = new URLClassLoader(new URL[] {root}, context)) {
      loader.loadClass(Payload.class.getName()).getMethod("run").invoke(null);
    }
  }
}
