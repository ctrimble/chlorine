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

import java.io.IOException;
import java.lang.invoke.MethodHandles.Lookup;
import java.net.URL;
import java.net.URLClassLoader;
import java.net.URLStreamHandlerFactory;
import java.security.CodeSource;
import java.security.ProtectionDomain;

import com.xiantrimble.chlorine.rewrite.ClassResource;

/**
 * Takes the place of {@link URLClassLoader} inside a sandbox: as the superclass of URL class
 * loaders written there, and as the loader returned when sandboxed code creates one. Unlike
 * {@link URLClassLoader}, it rewrites every class it finds with the sandbox's rules. The
 * sandbox's own loader is one of these.
 */
public class SealedURLClassLoader extends URLClassLoader {
  static {
    registerAsParallelCapable();
  }

  private final Sandbox sandbox;

  protected SealedURLClassLoader(URL[] urls, Lookup caller) {
    this(Sealing.admit(caller, SealedURLClassLoader.class), null, urls, null, null);
  }

  protected SealedURLClassLoader(URL[] urls, ClassLoader parent, Lookup caller) {
    this(Sealing.admit(caller, SealedURLClassLoader.class), null, urls, parent, null);
  }

  protected SealedURLClassLoader(URL[] urls, ClassLoader parent, URLStreamHandlerFactory factory, Lookup caller) {
    this(Sealing.admit(caller, SealedURLClassLoader.class), null, urls, parent, factory);
  }

  protected SealedURLClassLoader(String name, URL[] urls, ClassLoader parent, Lookup caller) {
    this(Sealing.admit(caller, SealedURLClassLoader.class), name, urls, parent, null);
  }

  protected SealedURLClassLoader(String name, URL[] urls, ClassLoader parent, URLStreamHandlerFactory factory,
      Lookup caller) {
    this(Sealing.admit(caller, SealedURLClassLoader.class), name, urls, parent, factory);
  }

  SealedURLClassLoader(Sandbox sandbox, String name, URL[] urls, ClassLoader parent, URLStreamHandlerFactory factory) {
    super(name, urls, sandbox.parentFor(parent), factory);
    this.sandbox = sandbox;
  }

  /** The sandbox's own loader, whose parent is the sandbox's view of the host. */
  SealedURLClassLoader(Sandbox sandbox, String name, URL[] urls, VisibilityLoader parent) {
    super(name, urls, parent);
    this.sandbox = sandbox;
  }

  /** Finds the class file the way {@link URLClassLoader} does, then rewrites it before defining it. */
  @Override
  protected Class<?> findClass(String name) throws ClassNotFoundException {
    String path = name.replace('.', '/') + ".class";
    URL url = findResource(path);
    if (url == null) throw new ClassNotFoundException(name);
    ClassResource resource;
    try {
      resource = ClassResource.read(url, path);
    } catch (IOException e) {
      throw new ClassNotFoundException(name, e);
    }
    byte[] rewritten = sandbox.rewrite(this, resource.bytes());
    definePackageFor(name, resource);
    return defineClass(name, rewritten, 0, rewritten.length, resource.codeSource());
  }

  /** Defines the package the way {@link URLClassLoader} does, from the jar's manifest, and enforces sealing. */
  private void definePackageFor(String className, ClassResource resource) {
    int dot = className.lastIndexOf('.');
    if (dot <= 0) return;
    String packageName = className.substring(0, dot);
    URL codeBase = resource.codeSource().getLocation();
    Package defined = getDefinedPackage(packageName);
    if (defined == null) {
      try {
        if (resource.manifest() != null) {
          definePackage(packageName, resource.manifest(), codeBase);
        } else {
          definePackage(packageName, null, null, null, null, null, null, null);
        }
        return;
      } catch (IllegalArgumentException alreadyDefined) {
        // another thread defined it first
        defined = getDefinedPackage(packageName);
      }
    }
    if (defined != null && defined.isSealed() && !defined.isSealed(codeBase)) {
      throw new SecurityException("sealing violation: package " + packageName + " is sealed");
    }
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
