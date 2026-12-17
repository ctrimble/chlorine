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

import java.lang.invoke.MethodHandles.Lookup;
import java.security.ProtectionDomain;

/**
 * Takes the place of {@link ClassLoader} as the superclass of class loaders written inside a
 * sandbox. The rewriter rebases them onto this class and passes each constructor the caller's
 * lookup, so only code loaded by the sandbox can create one, and every class it defines is
 * rewritten by the sandbox's rules.
 */
public abstract class SealedClassLoader extends ClassLoader {
  static {
    registerAsParallelCapable();
  }

  private final Sandbox sandbox;

  protected SealedClassLoader(Lookup caller) {
    this(Sealing.admit(caller, SealedClassLoader.class), null, null);
  }

  protected SealedClassLoader(ClassLoader parent, Lookup caller) {
    this(Sealing.admit(caller, SealedClassLoader.class), null, parent);
  }

  protected SealedClassLoader(String name, ClassLoader parent, Lookup caller) {
    this(Sealing.admit(caller, SealedClassLoader.class), name, parent);
  }

  private SealedClassLoader(Sandbox sandbox, String name, ClassLoader parent) {
    super(name, sandbox.parentFor(parent));
    this.sandbox = sandbox;
  }

  Sandbox sandbox() {
    return sandbox;
  }

  Class<?> sealedDefine(String name, byte[] bytes, ProtectionDomain domain) {
    return defineClass(name, bytes, 0, bytes.length, domain);
  }

  Class<?> sealedLoad(String name, boolean resolve) throws ClassNotFoundException {
    return loadClass(name, resolve);
  }
}
