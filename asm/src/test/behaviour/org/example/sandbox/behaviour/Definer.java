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
package org.example.sandbox.behaviour;

import java.io.InputStream;
import java.lang.invoke.MethodHandles;

/** Defines a class from bytes whose class file exists nowhere on a class path. */
public class Definer {
  public static String run() throws Throwable {
    byte[] bytes;
    try (InputStream in = Definer.class.getResourceAsStream("Generated.bytes")) {
      bytes = in.readAllBytes();
    }
    Class<?> generated = MethodHandles.lookup().defineClass(bytes);
    Object instance = generated.getMethod("make").invoke(null);
    return String.valueOf(generated.getField("on").get(instance));
  }
}
