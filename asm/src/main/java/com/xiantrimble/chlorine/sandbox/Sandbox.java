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

import java.io.UncheckedIOException;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandleInfo;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodHandles.Lookup;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.net.MalformedURLException;
import java.net.URL;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.xiantrimble.chlorine.rewrite.ClassFileLocator;
import com.xiantrimble.chlorine.rewrite.ClassRewriter;
import com.xiantrimble.chlorine.rewrite.MethodRef;
import com.xiantrimble.chlorine.rewrite.RuleSet;
import com.xiantrimble.chlorine.rewrite.RuleSet.Kind;
import com.xiantrimble.chlorine.rewrite.RuleSet.Redirect;

/**
 * Loads classes so that a rule set applies to all of their code, including code they load
 * later through class loaders of their own, through reflection, through method handles or by
 * defining classes from bytes.
 *
 * <p>Every class the sandbox loads is rewritten. On top of the caller's rules, the rewrite
 * applies the sandbox's own rules, which send each way of loading, defining, reflecting on or
 * looking up code through {@link Seal}. Those checks apply the same rules to whatever is
 * reached, so a reflective call to a redirected method lands on its replacement, and a class
 * defined from bytes is rewritten first. Class loaders written inside the sandbox are rebased
 * onto {@link SealedClassLoader}, {@link SealedSecureClassLoader} or
 * {@link SealedURLClassLoader}, and any other loader they name is replaced with the
 * sandbox's own.
 *
 * <p>Sandboxed code sees only the classes it may link to: packages java.base exports, the
 * packages {@link Builder#share shared} with the host, and the Chlorine classes that
 * rewritten code calls. Code in shared packages is loaded by the host and is not rewritten,
 * so share only code that is meant to be called. Reflection on, and method handles for, any
 * other class are denied, as are loading native code, starting processes, defining module
 * layers and loading services, because each would run code the rules never see.
 *
 * <p>The sandbox can only see class files it reads through its own loaders, so its classpath
 * must not also be on the host's classpath.
 */
public final class Sandbox {
  private static final String CHLORINE = "com.xiantrimble.chlorine.";

  /** The Chlorine classes rewritten code links to. */
  private static final Set<String> LINKABLE = Set.of(
      "com.xiantrimble.chlorine.sandbox.Seal",
      "com.xiantrimble.chlorine.sandbox.SealedClassLoader",
      "com.xiantrimble.chlorine.sandbox.SealedSecureClassLoader",
      "com.xiantrimble.chlorine.sandbox.SealedURLClassLoader",
      "com.xiantrimble.chlorine.runtime.Dispatch",
      "com.xiantrimble.chlorine.runtime.Denied");

  private static final Module JAVA_BASE = Object.class.getModule();

  private final RuleSet callerRules;
  private final RuleSet rules;
  private final ClassLoader hostLoader;
  private final List<String> shared;
  private final Set<String> hidden;
  private final VisibilityLoader visibility;
  private final SealedURLClassLoader loader;
  private final ClassFileLocator hostClassFiles;
  private final Map<Redirect, MethodHandle> targets = new ConcurrentHashMap<>();

  private Sandbox(Builder builder) {
    this.callerRules = builder.rules;
    this.rules = builder.rules.toBuilder().include(SealRules.RULES).build();
    this.hostLoader = builder.hostLoader;
    this.shared = List.copyOf(builder.shared);
    this.hidden = Set.copyOf(builder.hidden);
    if (builder.strictSharing) new SharedPackageCheck(hostLoader).check(shared);
    this.hostClassFiles = ClassFileLocator.of(hostLoader);
    this.visibility = new VisibilityLoader(this);
    this.loader = new SealedURLClassLoader(this, builder.name, builder.classpath.toArray(new URL[0]), visibility);
  }

  public static Builder builder() {
    return new Builder();
  }

  /** The loader for the sandbox's classpath. */
  public ClassLoader loader() {
    return loader;
  }

  /** Loads a class from the sandbox's classpath, without initializing it. */
  public Class<?> loadClass(String name) throws ClassNotFoundException {
    return Class.forName(name, false, loader);
  }

  /** The rules the sandbox was built with. */
  public RuleSet callerRules() {
    return callerRules;
  }

  /** Every rule the sandbox applies: the caller's rules and the sandbox's own. */
  public RuleSet rules() {
    return rules;
  }

  /** True when {@code type} was loaded or defined by this sandbox. */
  public boolean contains(Class<?> type) {
    return Sealing.sandboxOf(type) == this;
  }

  ClassLoader hostLoader() {
    return hostLoader;
  }

  /** Rewrites a class that {@code definer} is about to define. */
  byte[] rewrite(ClassLoader definer, byte[] classFile) {
    ClassFileLocator locator = definer == null ? hostClassFiles : ClassFileLocator.of(definer).or(hostClassFiles);
    try {
      return new ClassRewriter(rules, locator).rewrite(classFile);
    } catch (UncheckedIOException e) {
      throw new ClassFormatError("Could not read a class file the rewrite needed: " + e.getMessage());
    }
  }

  /** The loader that stands in for {@code requested} inside the sandbox. */
  ClassLoader parentFor(ClassLoader requested) {
    return requested != null && Sealing.sandboxOf(requested) == this ? requested : loader;
  }

  /** True when sandboxed code may link to a class with this name. */
  boolean mayLink(String name) {
    if (LINKABLE.contains(name)) return true;
    if (name.startsWith(CHLORINE)) return false;
    return isShared(name) || isPlatformName(name);
  }

  boolean isPlatformName(String name) {
    String packageName = packageOf(name);
    return JAVA_BASE.getPackages().contains(packageName) && JAVA_BASE.isExported(packageName)
        && !hidden.contains(packageName);
  }

  private boolean isShared(String name) {
    for (String prefix : shared) {
      if (name.startsWith(prefix)) return true;
    }
    return false;
  }

  /** True when a class sandboxed code asked for by name is one it may see. */
  boolean isVisible(Class<?> type) {
    if (type.getModule() == JAVA_BASE) {
      String packageName = type.getPackageName();
      return JAVA_BASE.isExported(packageName) && !hidden.contains(packageName);
    }
    String name = type.getName();
    if (LINKABLE.contains(name)) return type.getClassLoader() == Sandbox.class.getClassLoader();
    if (!isShared(name)) return false;
    // The host loader may hand out a class its parent defined, so compare with what it returns.
    try {
      return Class.forName(name, false, hostLoader) == type;
    } catch (ClassNotFoundException | LinkageError e) {
      return false;
    }
  }

  /** True when {@code name} is one of the Chlorine classes rewritten code calls. */
  static boolean isLinkable(String name) {
    return LINKABLE.contains(name);
  }

  /**
   * Allows reflection on, and method handles for, members of {@code declaring} only when it is
   * one of the sandbox's classes or a class it may see that isn't part of Chlorine.
   */
  void checkReflective(Class<?> declaring) {
    if (!mayReflectOn(declaring)) {
      Class<?> type = declaring;
      while (type.isArray()) type = type.getComponentType();
      throw Sealing.denied("access to " + type.getName());
    }
  }

  /** True when {@link #checkReflective} allows reflection on members of {@code declaring}. */
  boolean mayReflectOn(Class<?> declaring) {
    Class<?> type = declaring;
    while (type.isArray()) type = type.getComponentType();
    if (contains(type) || type.isPrimitive()) return true;
    return !type.getName().startsWith(CHLORINE) && isVisible(type);
  }

  /**
   * Applies the rules to a method handle that sandboxed code obtained. A handle for a member
   * the rules redirect becomes a handle for its replacement, and one for a denied member
   * throws {@link SecurityException}. The result has the original's type.
   */
  MethodHandle seal(MethodHandle original, MethodRef member, Kind kind, Lookup caller) {
    Redirect redirect = rules.redirectFor(member);
    if (redirect == null || redirect.kind() != kind) return original;
    MethodType type = original.type();
    MethodHandle target;
    if (redirect.denied()) {
      MethodHandle thrower = MethodHandles.throwException(type.returnType(), SecurityException.class);
      thrower = MethodHandles.insertArguments(thrower, 0, Sealing.denied("calls to " + member));
      target = MethodHandles.dropArguments(thrower, 0, type.parameterList());
    } else {
      target = target(redirect);
      if (redirect.passesCallerLookup()) {
        target = MethodHandles.insertArguments(target, target.type().parameterCount() - 1, caller);
      }
      target = target.asType(type);
    }
    return original.isVarargsCollector() ? target.asVarargsCollector(type.lastParameterType()) : target;
  }

  /** True when the rules redirect or deny {@code member} for calls of this kind. */
  boolean redirects(MethodRef member, Kind kind) {
    Redirect redirect = rules.redirectFor(member);
    return redirect != null && redirect.kind() == kind;
  }

  /**
   * True when a super call to {@code member} stays as it is. The rewriter leaves those
   * {@code invokespecial} calls alone, so special method handles for them must too, or a
   * {@code findSpecial} stand-in for {@code super.m()} would call the override again.
   */
  boolean keepsSpecial(MethodRef member) {
    return rules.keepsSuperCalls(member);
  }

  /** Seals a special handle, as {@link Lookup#findSpecial} makes for a super call. */
  MethodHandle sealSpecial(MethodHandle original, Lookup lookup, Class<?> refc, String name, Lookup caller) {
    return seal(original, lookup, refc, name, Kind.INSTANCE, caller, true);
  }

  /** Seals a handle {@code lookup} produced for a member named {@code name} of {@code refc}. */
  MethodHandle seal(MethodHandle original, Lookup lookup, Class<?> refc, String name, Kind kind, Lookup caller) {
    return seal(original, lookup, refc, name, kind, caller, false);
  }

  private MethodHandle seal(MethodHandle original, Lookup lookup, Class<?> refc, String name, Kind kind,
      Lookup caller, boolean special) {
    Class<?> declaring;
    MethodType type;
    try {
      MethodHandleInfo info = lookup.revealDirect(original);
      declaring = info.getDeclaringClass();
      type = info.getMethodType();
    } catch (IllegalArgumentException notDirect) {
      // caller-sensitive methods come back wrapped; find the declaring class the slow way
      type = kind == Kind.STATIC ? original.type() : original.type().dropParameterTypes(0, 1);
      declaring = kind == Kind.CONSTRUCTOR ? refc : declaringClass(refc, name, type);
      if (kind == Kind.CONSTRUCTOR) type = type.changeReturnType(void.class);
    }
    checkReflective(declaring);
    MethodRef member = MethodRef.of(declaring, name, type.toMethodDescriptorString());
    if (special && keepsSpecial(member)) return original;
    return seal(original, member, kind, caller);
  }

  /** The replacement for a redirected member, as a method handle. */
  MethodHandle target(Redirect redirect) {
    return targets.computeIfAbsent(redirect, r -> {
      MethodRef to = r.to();
      try {
        Class<?> owner = Class.forName(to.owner().replace('/', '.'), false, hostLoader);
        MethodType type = MethodType.fromMethodDescriptorString(to.descriptor(), hostLoader);
        return MethodHandles.publicLookup().findStatic(owner, to.name(), type);
      } catch (ReflectiveOperationException e) {
        throw new IllegalStateException("The replacement for " + r.from() + " isn't a public static method: " + to, e);
      }
    });
  }

  private static Class<?> declaringClass(Class<?> refc, String name, MethodType type) {
    Deque<Class<?>> interfaces = new ArrayDeque<>();
    for (Class<?> c = refc; c != null; c = c.getSuperclass()) {
      if (declares(c, name, type)) return c;
      interfaces.addAll(Arrays.asList(c.getInterfaces()));
    }
    Set<Class<?>> seen = new HashSet<>();
    while (!interfaces.isEmpty()) {
      Class<?> i = interfaces.removeFirst();
      if (!seen.add(i)) continue;
      if (declares(i, name, type)) return i;
      interfaces.addAll(Arrays.asList(i.getInterfaces()));
    }
    return refc;
  }

  private static boolean declares(Class<?> c, String name, MethodType type) {
    for (Method m : c.getDeclaredMethods()) {
      if (m.getName().equals(name) && m.getReturnType() == type.returnType()
          && Arrays.equals(m.getParameterTypes(), type.parameterArray())) {
        return true;
      }
    }
    return false;
  }

  private static String packageOf(String name) {
    int dot = name.lastIndexOf('.');
    return dot < 0 ? "" : name.substring(0, dot);
  }

  public static final class Builder {
    private String name = "chlorine-sandbox";
    private final List<URL> classpath = new ArrayList<>();
    private RuleSet rules = RuleSet.EMPTY;
    private ClassLoader hostLoader = Sandbox.class.getClassLoader();
    private final Set<String> shared = new LinkedHashSet<>();
    private final Set<String> hidden = new LinkedHashSet<>(Set.of("java.lang.foreign"));
    private boolean strictSharing = true;

    private Builder() {}

    public Builder name(String name) {
      this.name = Objects.requireNonNull(name);
      return this;
    }

    /** Adds a directory or jar to the sandbox's classpath. */
    public Builder classpath(URL... urls) {
      for (URL url : urls) classpath.add(Objects.requireNonNull(url));
      return this;
    }

    /** Adds a directory or jar to the sandbox's classpath. */
    public Builder classpath(Path... paths) {
      for (Path path : paths) {
        try {
          classpath.add(path.toUri().toURL());
        } catch (MalformedURLException e) {
          throw new IllegalArgumentException(path.toString(), e);
        }
      }
      return this;
    }

    /** The rules to apply to every class the sandbox loads. */
    public Builder rules(RuleSet rules) {
      this.rules = Objects.requireNonNull(rules);
      return this;
    }

    /**
     * Lets sandboxed code use the host's classes in these packages and their subpackages.
     * They are loaded by the host loader and are not rewritten, so shared code must not load
     * or define classes on behalf of sandboxed code. See {@link #strictSharing(boolean)}.
     */
    public Builder share(String... packageNames) {
      for (String packageName : packageNames) {
        if (packageName.startsWith(CHLORINE)) {
          throw new IllegalArgumentException("Chlorine's own packages can't be shared: " + packageName);
        }
        shared.add(packageName.endsWith(".") ? packageName : packageName + ".");
      }
      return this;
    }

    /**
     * Whether {@link #build()} refuses shared packages that could load classes outside the
     * rules. On by default: a shared class that is a class loader, creates one, or defines
     * classes makes {@code build()} throw. The check reads class files, so it can't see shared
     * code that reaches a loader through reflection. Turn it off only for shared code you trust
     * not to load classes for sandboxed code.
     */
    public Builder strictSharing(boolean strictSharing) {
      this.strictSharing = strictSharing;
      return this;
    }

    /** Hides these java.base packages from sandboxed code. java.lang.foreign is always hidden. */
    public Builder hide(String... packageNames) {
      hidden.addAll(Arrays.asList(packageNames));
      return this;
    }

    /** The loader shared packages come from. Defaults to the loader that loaded Chlorine. */
    public Builder hostLoader(ClassLoader hostLoader) {
      this.hostLoader = Objects.requireNonNull(hostLoader);
      return this;
    }

    public Sandbox build() {
      return new Sandbox(this);
    }
  }
}
