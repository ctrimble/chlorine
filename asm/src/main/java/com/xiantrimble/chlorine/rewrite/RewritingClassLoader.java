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
import java.net.JarURLConnection;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLClassLoader;
import java.security.CodeSigner;
import java.security.CodeSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * A URL class loader that rewrites every class it defines with a {@link RuleSet}.
 *
 * <p>Delegation is parent-first, as usual, except for isolated packages: classes in those
 * packages are always loaded and rewritten here, even when the parent could load them too.
 * Classes that come from the parent are not rewritten.</p>
 */
public class RewritingClassLoader extends URLClassLoader {
  static {
    registerAsParallelCapable();
  }

  private final ClassRewriter rewriter;
  private final Predicate<String> isolated;

  protected RewritingClassLoader(Builder builder) {
    super(builder.name, builder.urls.toArray(new URL[0]), builder.parent);
    this.isolated = builder.isolated;
    this.rewriter = new ClassRewriter(builder.rules, ClassFileLocator.of(this));
  }

  public static Builder builder() {
    return new Builder();
  }

  public RuleSet rules() {
    return rewriter.rules();
  }

  @Override
  protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
    if (!isolated.test(name)) return super.loadClass(name, resolve);
    synchronized (getClassLoadingLock(name)) {
      Class<?> loaded = findLoadedClass(name);
      if (loaded == null) loaded = findClass(name);
      if (resolve) resolveClass(loaded);
      return loaded;
    }
  }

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
    byte[] rewritten = rewriter.rewrite(original);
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
    CodeSource source = new CodeSource(codeBase(resource, path), (CodeSigner[]) null);
    return defineClass(name, rewritten, 0, rewritten.length, source);
  }

  private static URL codeBase(URL resource, String path) {
    try {
      if ("jar".equals(resource.getProtocol())) {
        return ((JarURLConnection) resource.openConnection()).getJarFileURL();
      }
      String spec = resource.toExternalForm();
      return spec.endsWith(path) ? new URL(spec.substring(0, spec.length() - path.length())) : resource;
    } catch (MalformedURLException e) {
      return resource;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  public static class Builder {
    private String name;
    private final List<URL> urls = new ArrayList<>();
    private ClassLoader parent = ClassLoader.getSystemClassLoader();
    private RuleSet rules = RuleSet.EMPTY;
    private Predicate<String> isolated = className -> false;

    protected Builder() {}

    public Builder name(String name) {
      this.name = name;
      return this;
    }

    public Builder url(URL url) {
      urls.add(Objects.requireNonNull(url));
      return this;
    }

    public Builder urls(URL... urls) {
      for (URL url : urls) url(url);
      return this;
    }

    public Builder parent(ClassLoader parent) {
      this.parent = parent;
      return this;
    }

    public Builder rules(RuleSet rules) {
      this.rules = Objects.requireNonNull(rules);
      return this;
    }

    /** Always loads (and rewrites) classes in these packages and their subpackages here. */
    public Builder isolate(String... packageNames) {
      for (String packageName : packageNames) {
        String prefix = packageName.endsWith(".") ? packageName : packageName + ".";
        Predicate<String> previous = isolated;
        isolated = className -> previous.test(className) || className.startsWith(prefix);
      }
      return this;
    }

    public RewritingClassLoader build() {
      return new RewritingClassLoader(this);
    }
  }
}
