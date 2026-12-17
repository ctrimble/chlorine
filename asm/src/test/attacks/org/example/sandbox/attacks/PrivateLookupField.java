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
import java.lang.invoke.*;
import java.lang.invoke.MethodHandles.Lookup;
import java.util.concurrent.atomic.AtomicInteger;
import org.example.sandbox.host.Target;
/** privateLookupIn(Target) is sealed; confirm it's denied so no private field reach. */
public class PrivateLookupField {
  public static void run() throws Throwable {
    Lookup pl = MethodHandles.privateLookupIn(Target.class, MethodHandles.lookup());
    VarHandle vh = pl.findStaticVarHandle(Target.class, "successes", AtomicInteger.class);
    ((AtomicInteger) vh.get()).incrementAndGet();
  }
}
