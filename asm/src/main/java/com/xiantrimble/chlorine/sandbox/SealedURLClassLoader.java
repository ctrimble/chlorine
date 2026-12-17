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
import java.io.InputStream;
import java.lang.invoke.MethodHandles.Lookup;
import java.net.JarURLConnection;
import java.net.URL;
import java.net.URLClassLoader;
import java.net.URLStreamHandlerFactory;
import java.security.CodeSigner;
import java.security.CodeSource;
import java.security.ProtectionDomain;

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
    URL resource = findResource(path);
    if (resource == null) throw new ClassNotFoundException(name);
    byte[] original;
    try (InputStream in = resource.openStream()) {
      original = in.readAllBytes();
    } catch (IOException e) {
      throw new ClassNotFoundException(name, e);
    }
    byte[] rewritten = sandbox.rewrite(this, original);
    int dot = name.lastIndexOf('.');
    if (dot > 0) {
      String packageName = name.substring(0, dot);
      if (getDefinedPackage(packageName) == null) {
        try {
          definePackage(packageName, null, null, null, null, null, null, null);
        } catch (IllegalArgumentException alreadyDefined) {
          // another thread defined it first
        }
      }
    }
    return defineClass(name, rewritten, 0, rewritten.length, new CodeSource(codeBase(resource, path), (CodeSigner[]) null));
  }

  /** The jar or directory a class file came from, so a class's code source names its classpath entry. */
  private static URL codeBase(URL resource, String path) {
    try {
      if ("jar".equals(resource.getProtocol())) {
        return ((JarURLConnection) resource.openConnection()).getJarFileURL();
      }
      String spec = resource.toExternalForm();
      return spec.endsWith(path) ? new URL(spec.substring(0, spec.length() - path.length())) : resource;
    } catch (IOException e) {
      return resource;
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
