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
import java.net.URLClassLoader;

/** A URLClassLoader subclass that finds Payload itself instead of asking its parent. */
public class ChildFirstURLLoader extends URLClassLoader {
  ChildFirstURLLoader(URL[] urls) {
    super(urls, ChildFirstURLLoader.class.getClassLoader());
  }

  @Override
  protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
    synchronized (getClassLoadingLock(name)) {
      if (name.equals(Payload.class.getName())) {
        Class<?> found = findLoadedClass(name);
        return found != null ? found : findClass(name);
      }
      return super.loadClass(name, resolve);
    }
  }

  public static void run() throws Exception {
    URL root = ChildFirstURLLoader.class.getProtectionDomain().getCodeSource().getLocation();
    try (ChildFirstURLLoader loader = new ChildFirstURLLoader(new URL[] {root})) {
      loader.loadClass(Payload.class.getName()).getMethod("run").invoke(null);
    }
  }
}
