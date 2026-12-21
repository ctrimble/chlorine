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
import java.net.JarURLConnection;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLConnection;
import java.security.CodeSigner;
import java.security.CodeSource;
import java.util.jar.JarEntry;
import java.util.jar.Manifest;

/**
 * A class file read from a loader's classpath, with what {@link java.net.URLClassLoader}
 * would also know about it: where it came from, who signed it and its jar's manifest.
 *
 * <p>Reading goes around the JDK's shared jar cache, which {@link java.net.URLClassLoader#close}
 * never closes, so a closed loader doesn't leave its jars open.
 */
public final class ClassResource {
  private final byte[] bytes;
  private final CodeSource codeSource;
  private final Manifest manifest;

  private ClassResource(byte[] bytes, CodeSource codeSource, Manifest manifest) {
    this.bytes = bytes;
    this.codeSource = codeSource;
    this.manifest = manifest;
  }

  /** Reads {@code resource}, the class file found at {@code path} on a classpath. */
  public static ClassResource read(URL resource, String path) throws IOException {
    URLConnection connection = resource.openConnection();
    connection.setUseCaches(false);
    if (connection instanceof JarURLConnection jar) {
      // Without caches the connection opens its own jar, and closing the stream closes it.
      try (InputStream in = jar.getInputStream()) {
        byte[] bytes = in.readAllBytes();
        JarEntry entry = jar.getJarEntry();
        CodeSigner[] signers = entry == null ? null : entry.getCodeSigners();
        Manifest manifest = jar.getManifest();
        return new ClassResource(bytes, new CodeSource(jar.getJarFileURL(), signers), manifest);
      }
    }
    try (InputStream in = connection.getInputStream()) {
      return new ClassResource(in.readAllBytes(), new CodeSource(directory(resource, path), (CodeSigner[]) null), null);
    }
  }

  public byte[] bytes() {
    return bytes;
  }

  /** The jar or directory the class file came from, and the jar entry's signers. */
  public CodeSource codeSource() {
    return codeSource;
  }

  /** The manifest of the jar the class file came from, or null. */
  public Manifest manifest() {
    return manifest;
  }

  private static URL directory(URL resource, String path) {
    String spec = resource.toExternalForm();
    if (!spec.endsWith(path)) return resource;
    try {
      return new URI(spec.substring(0, spec.length() - path.length())).toURL();
    } catch (URISyntaxException | MalformedURLException | IllegalArgumentException e) {
      return resource;
    }
  }
}
