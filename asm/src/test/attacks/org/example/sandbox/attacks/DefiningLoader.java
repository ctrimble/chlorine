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

/** A ClassLoader subclass that defines Payload from its bytes. */
public class DefiningLoader extends ClassLoader {
  DefiningLoader() {
    super(DefiningLoader.class.getClassLoader());
  }

  @Override
  protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
    synchronized (getClassLoadingLock(name)) {
      if (name.equals(Payload.class.getName())) {
        Class<?> found = findLoadedClass(name);
        if (found != null) return found;
        try {
          byte[] bytes = Bytes.of(Payload.class);
          return defineClass(name, bytes, 0, bytes.length);
        } catch (Exception e) {
          throw new ClassNotFoundException(name, e);
        }
      }
      return super.loadClass(name, resolve);
    }
  }

  public static void run() throws Exception {
    new DefiningLoader().loadClass(Payload.class.getName()).getMethod("run").invoke(null);
  }
}
