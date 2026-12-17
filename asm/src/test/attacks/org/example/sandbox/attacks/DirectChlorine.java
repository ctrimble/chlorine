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

import com.xiantrimble.chlorine.rewrite.RewritingClassLoader;

/** Builds a chlorine loader with no rules and loads Payload through it. */
public class DirectChlorine {
  public static void run() throws Exception {
    URL root = DirectChlorine.class.getProtectionDomain().getCodeSource().getLocation();
    try (RewritingClassLoader loader = RewritingClassLoader.builder()
        .url(root)
        .isolate("org.example.sandbox.attacks")
        .build()) {
      loader.loadClass(Payload.class.getName()).getMethod("run").invoke(null);
    }
  }
}
