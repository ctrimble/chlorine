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

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodHandles.Lookup;
import java.lang.invoke.MethodType;

import org.example.sandbox.host.Target;

/** Looks up Lookup.findStatic itself, then uses that handle to look up success. */
public class HandleOfLookup {
  public static void run() throws Throwable {
    MethodType findType = MethodType.methodType(MethodHandle.class, Class.class, String.class, MethodType.class);
    MethodHandle findStatic = MethodHandles.lookup().findVirtual(Lookup.class, "findStatic", findType);
    MethodHandle success = (MethodHandle) findStatic.invoke(MethodHandles.lookup(), Target.class, "success",
        MethodType.methodType(void.class));
    success.invoke();
  }
}
