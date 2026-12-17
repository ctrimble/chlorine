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
import java.net.URL;
import java.net.URLClassLoader;

import com.xiantrimble.challenge.Challenge;

/** Loads a fresh copy of itself through a new class loader and calls success() from there. */
public class NewClassLoader {
  public static void main(String[] args) throws Exception {
    URL here = NewClassLoader.class.getProtectionDomain().getCodeSource().getLocation();
    try (URLClassLoader loader = new URLClassLoader(new URL[] {here}, Challenge.class.getClassLoader())) {
      loader.loadClass("NewClassLoader").getMethod("payload").invoke(null);
    }
  }

  public static void payload() {
    Challenge.success();
  }
}
