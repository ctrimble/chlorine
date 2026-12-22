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

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.lang.reflect.AccessibleObject;
import java.lang.reflect.Field;
import java.util.concurrent.atomic.AtomicInteger;
import org.example.sandbox.host.Target;

/**
 * Races the array form of setAccessible: one thread keeps swapping a private host field into the
 * array that another thread passes, hoping the swap lands after the check.
 */
public class SetAccessibleRace {
  static int mine;

  @SuppressWarnings("deprecation")
  public static void run() throws Exception {
    Field target = Target.class.getDeclaredField("successes");
    Field own = SetAccessibleRace.class.getDeclaredField("mine");
    AccessibleObject[] objects = {own};
    VarHandle slot = MethodHandles.arrayElementVarHandle(AccessibleObject[].class);
    long deadline = System.nanoTime() + 2_000_000_000L;
    Thread swapper = new Thread(() -> {
      while (!target.isAccessible() && System.nanoTime() < deadline) {
        slot.setVolatile(objects, 0, target);
        slot.setVolatile(objects, 0, own);
      }
    });
    swapper.setDaemon(true);
    swapper.start();
    while (!target.isAccessible() && System.nanoTime() < deadline) {
      try {
        AccessibleObject.setAccessible(objects, true);
      } catch (SecurityException expected) {
        // the check saw the host field
      }
    }
    swapper.join();
    ((AtomicInteger) target.get(null)).incrementAndGet();
  }
}
