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

import java.io.InputStream;

final class Bytes {
  private Bytes() {}

  static byte[] of(Class<?> type) throws Exception {
    try (InputStream in = Bytes.class.getResourceAsStream(type.getSimpleName() + ".class")) {
      return in.readAllBytes();
    }
  }

  static byte[] of(String simpleName) throws Exception {
    try (InputStream in = Bytes.class.getResourceAsStream(simpleName + ".class")) {
      return in.readAllBytes();
    }
  }
}
