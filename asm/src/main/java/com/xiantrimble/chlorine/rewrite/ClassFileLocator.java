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
package com.xiantrimble.chlorine.rewrite;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Map;

/**
 * Finds the bytes of a class file by internal name without loading the class. The rewriter
 * uses it to walk class hierarchies, so it never has to load a class through the loader that
 * is in the middle of defining one.
 */
@FunctionalInterface
public interface ClassFileLocator {

  /** @return the class file bytes, or null when the class can't be found. */
  byte[] locate(String internalName);

  /** Reads class files as resources of a class loader; null means the system loader. */
  static ClassFileLocator of(ClassLoader loader) {
    return internalName -> {
      String resource = internalName + ".class";
      try (InputStream in = loader == null
          ? ClassLoader.getSystemResourceAsStream(resource)
          : loader.getResourceAsStream(resource)) {
        return in == null ? null : in.readAllBytes();
      } catch (IOException e) {
        throw new UncheckedIOException("Could not read " + resource, e);
      }
    };
  }

  /** Class files held in memory, keyed by internal name. */
  static ClassFileLocator of(Map<String, byte[]> classFiles) {
    return classFiles::get;
  }

  /** Looks here first, then in {@code other}. */
  default ClassFileLocator or(ClassFileLocator other) {
    return internalName -> {
      byte[] found = locate(internalName);
      return found != null ? found : other.locate(internalName);
    };
  }
}
