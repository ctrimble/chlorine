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

import org.example.sandbox.host.Target;

/**
 * Calls success through every chain in {@link ReflectionChains#patterns()}: reflection and method handles nested
 * from 1 to 24 levels deep, alone and mixed.
 */
public class NestedInvoke {
  public static void run() throws Throwable {
    for (String pattern : ReflectionChains.patterns()) {
      run(pattern);
    }
  }

  public static void run(String pattern) throws Throwable {
    ReflectionChains.call(Target.class.getMethod("success"), null, new Object[0], pattern);
  }
}
