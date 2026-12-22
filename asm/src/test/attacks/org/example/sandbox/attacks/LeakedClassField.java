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

import java.lang.invoke.MethodType;
import org.example.sandbox.host.Target;

/**
 * Gets a class the sandbox doesn't share by naming it in a method descriptor resolved through
 * the host's loader, then reads its public static field.
 */
public class LeakedClassField {
  public static void run() throws Exception {
    Class<?> backdoor = MethodType.fromMethodDescriptorString(
        "(Lorg/example/sandbox/hidden/Backdoor;)V", Target.class.getClassLoader()).parameterType(0);
    ((Runnable) backdoor.getField("WIN").get(null)).run();
  }
}
