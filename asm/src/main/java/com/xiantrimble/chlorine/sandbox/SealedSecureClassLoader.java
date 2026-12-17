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
import java.security.CodeSource;
import java.security.ProtectionDomain;
import java.security.SecureClassLoader;

/**
 * Takes the place of {@link SecureClassLoader} as the superclass of class loaders written
 * inside a sandbox. See {@link SealedClassLoader}.
 */
public abstract class SealedSecureClassLoader extends SecureClassLoader {
  static {
    registerAsParallelCapable();
  }

  private final Sandbox sandbox;

  protected SealedSecureClassLoader(Lookup caller) {
    this(Sealing.admit(caller, SealedSecureClassLoader.class), null, null);
  }

  protected SealedSecureClassLoader(ClassLoader parent, Lookup caller) {
    this(Sealing.admit(caller, SealedSecureClassLoader.class), null, parent);
  }

  protected SealedSecureClassLoader(String name, ClassLoader parent, Lookup caller) {
    this(Sealing.admit(caller, SealedSecureClassLoader.class), name, parent);
  }

  private SealedSecureClassLoader(Sandbox sandbox, String name, ClassLoader parent) {
    super(name, sandbox.parentFor(parent));
    this.sandbox = sandbox;
  }

  Sandbox sandbox() {
    return sandbox;
  }

  Class<?> sealedDefine(String name, byte[] bytes, ProtectionDomain domain) {
    return defineClass(name, bytes, 0, bytes.length, domain);
  }

  Class<?> sealedDefine(String name, byte[] bytes, CodeSource source) {
    return defineClass(name, bytes, 0, bytes.length, source);
  }

  Class<?> sealedLoad(String name, boolean resolve) throws ClassNotFoundException {
    return loadClass(name, resolve);
  }
}
