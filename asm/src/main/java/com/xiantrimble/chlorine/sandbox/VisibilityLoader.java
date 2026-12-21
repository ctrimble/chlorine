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
package com.xiantrimble.chlorine.sandbox;

import java.net.URL;
import java.util.Collections;
import java.util.Enumeration;

/**
 * The parent of a sandbox's loader. It shows sandboxed code only the classes it may link to:
 * classes in packages that java.base exports, classes in packages the sandbox shares with the
 * host, and the few Chlorine classes that rewritten code calls. Everything else on the host
 * is hidden.
 */
final class VisibilityLoader extends ClassLoader {
  static {
    registerAsParallelCapable();
  }

  private final Sandbox sandbox;

  VisibilityLoader(Sandbox sandbox) {
    super("chlorine-visibility", null);
    this.sandbox = sandbox;
  }

  @Override
  protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
    if (!sandbox.mayLink(name)) throw new ClassNotFoundException(name);
    Class<?> type;
    if (Sandbox.isLinkable(name)) {
      // Rewritten code links to the Chlorine classes this sandbox runs on, wherever the host is.
      type = Class.forName(name, false, Sandbox.class.getClassLoader());
    } else if (sandbox.isPlatformName(name)) {
      type = Class.forName(name, false, null);
    } else {
      type = Class.forName(name, false, sandbox.hostLoader());
    }
    if (!sandbox.isVisible(type)) throw new ClassNotFoundException(name);
    return type;
  }

  @Override
  public URL getResource(String name) {
    return null;
  }

  @Override
  public Enumeration<URL> getResources(String name) {
    return Collections.emptyEnumeration();
  }
}
