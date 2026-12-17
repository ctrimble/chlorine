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
package org.example.sandbox.leaky.helper;

import java.net.URL;
import java.net.URLClassLoader;

/** Host code that loads and runs a class. Shared with a sandbox, it runs that class unrewritten. */
public final class Loaders {
  private Loaders() {}

  public static void runFrom(URL root, String className) throws Exception {
    try (URLClassLoader loader = new URLClassLoader(new URL[] {root}, Loaders.class.getClassLoader())) {
      loader.loadClass(className).getMethod("run").invoke(null);
    }
  }
}
