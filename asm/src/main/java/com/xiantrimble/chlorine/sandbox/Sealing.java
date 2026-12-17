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

/** Checks shared by the sealed loaders and {@link Seal}. */
final class Sealing {
  private Sealing() {}

  /** The sandbox that defined {@code loader}, or null when it isn't one of the sealed loaders. */
  static Sandbox sandboxOf(ClassLoader loader) {
    if (loader instanceof SealedURLClassLoader) return ((SealedURLClassLoader) loader).sandbox();
    if (loader instanceof SealedClassLoader) return ((SealedClassLoader) loader).sandbox();
    if (loader instanceof SealedSecureClassLoader) return ((SealedSecureClassLoader) loader).sandbox();
    return null;
  }

  /** The sandbox that loaded {@code type}, or null. */
  static Sandbox sandboxOf(Class<?> type) {
    while (type.isArray()) type = type.getComponentType();
    return sandboxOf(type.getClassLoader());
  }

  /**
   * Checks a lookup the rewriter passed in: it must have full privilege, and its class must
   * have been loaded by a sandbox.
   */
  static Sandbox sandbox(Lookup caller) {
    if (caller == null || !caller.hasFullPrivilegeAccess()) {
      throw new SecurityException("Chlorine only accepts the caller's own lookup");
    }
    Sandbox sandbox = sandboxOf(caller.lookupClass());
    if (sandbox == null) {
      throw new SecurityException(caller.lookupClass().getName() + " wasn't loaded by a sandbox");
    }
    return sandbox;
  }

  /** Lets a sandboxed subclass of {@code base} call one of its constructors. */
  static Sandbox admit(Lookup caller, Class<?> base) {
    Sandbox sandbox = sandbox(caller);
    if (!base.isAssignableFrom(caller.lookupClass())) {
      throw new SecurityException(caller.lookupClass().getName() + " doesn't extend " + base.getName());
    }
    return sandbox;
  }

  static SecurityException denied(String what) {
    return new SecurityException("Chlorine denies " + what);
  }
}
