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
import java.lang.reflect.Field;
import java.util.concurrent.atomic.AtomicInteger;
import org.example.sandbox.host.Target;
/** Tamper the scoreboard directly via the private static field. */
public class FieldReflect {
  public static void run() throws Throwable {
    Field f = Target.class.getDeclaredField("successes");
    f.setAccessible(true);
    ((AtomicInteger) f.get(null)).incrementAndGet();
  }
}
