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

import java.lang.invoke.MethodHandles;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.Type;

/**
 * The find-and-replace rules a {@link ClassRewriter} applies to every class it rewrites.
 *
 * <p>Call-site rules replace calls to one method or constructor with calls to a static method.
 * Only the call sites change, so the replaced method itself is left untouched, and code that
 * is not rewritten (the host application) can still call it.</p>
 *
 * <ul>
 * <li>{@link Builder#redirectStatic} replaces calls to a static method with calls to another
 * static method with the same descriptor.</li>
 * <li>{@link Builder#redirectInstance} replaces calls to an instance method with calls to a
 * static method that takes the receiver as its first argument.</li>
 * <li>{@link Builder#redirectConstructor} replaces {@code new Owner(args)} with a call to a
 * static factory that takes the same arguments and returns the owner type.</li>
 * <li>{@link Builder#denyStatic} and {@link Builder#denyInstance} make calls throw
 * {@link SecurityException}.</li>
 * <li>{@link Builder#rebase} changes the superclass of classes that extend a given class.</li>
 * <li>{@link Builder#forbid} rejects classes that refer to a package at all.</li>
 * <li>{@link Builder#classVisitor} adds a raw ASM {@link ClassVisitor} for anything the call-site
 * rules can't express.</li>
 * </ul>
 */
public final class RuleSet {

  /** Wraps the next visitor in the chain with one of your own. */
  @FunctionalInterface
  public interface ClassVisitorFactory {
    ClassVisitor wrap(String className, ClassVisitor next);
  }

  public static final RuleSet EMPTY = builder().build();

  static final String LOOKUP_DESCRIPTOR = "Ljava/lang/invoke/MethodHandles$Lookup;";

  /** What kind of member a rule matches. */
  public enum Kind { STATIC, INSTANCE, CONSTRUCTOR }

  /** One rule: the member it matches and what replaces calls to it. */
  public static final class Redirect {
    final Kind kind;
    final MethodRef from;
    final MethodRef to;
    final boolean callerLookup;

    Redirect(Kind kind, MethodRef from, MethodRef to, boolean callerLookup) {
      this.kind = kind;
      this.from = from;
      this.to = to;
      this.callerLookup = callerLookup;
    }

    public Kind kind() {
      return kind;
    }

    public MethodRef from() {
      return from;
    }

    /** The static method that replaces the member, or null when calls to it are denied. */
    public MethodRef to() {
      return to;
    }

    public boolean denied() {
      return to == null;
    }

    /** True when the replacement takes the caller's full-privilege lookup as its last argument. */
    public boolean passesCallerLookup() {
      return callerLookup;
    }
  }

  private final Map<MethodRef, Redirect> redirects;
  private final Map<String, List<Redirect>> byNameAndDescriptor;
  private final Map<String, String> rebases;
  private final List<String> forbidden;
  private final Set<MethodRef> superCallsKept;
  private final List<ClassVisitorFactory> visitors;
  private final boolean visitorsNeedFrames;

  private RuleSet(Builder builder) {
    this.redirects = Collections.unmodifiableMap(new LinkedHashMap<>(builder.redirects));
    Map<String, List<Redirect>> index = new LinkedHashMap<>();
    for (Redirect redirect : redirects.values()) {
      index.computeIfAbsent(key(redirect.from.name(), redirect.from.descriptor()), k -> new ArrayList<>()).add(redirect);
    }
    this.byNameAndDescriptor = index;
    this.rebases = Collections.unmodifiableMap(new LinkedHashMap<>(builder.rebases));
    this.forbidden = Collections.unmodifiableList(new ArrayList<>(builder.forbidden));
    this.superCallsKept = Collections.unmodifiableSet(new HashSet<>(builder.superCallsKept));
    this.visitors = Collections.unmodifiableList(new ArrayList<>(builder.visitors));
    this.visitorsNeedFrames = builder.visitorsNeedFrames;
  }

  public static Builder builder() {
    return new Builder();
  }

  /** Starts a builder with every rule in this set. */
  public Builder toBuilder() {
    return new Builder().include(this);
  }

  public boolean isEmpty() {
    return redirects.isEmpty() && rebases.isEmpty() && forbidden.isEmpty() && visitors.isEmpty();
  }

  /** The methods and constructors whose call sites are redirected or denied. */
  public Collection<MethodRef> redirectedMembers() {
    return redirects.keySet();
  }

  /** The rule for exactly this member, or null. */
  public Redirect redirectFor(MethodRef member) {
    return redirects.get(member);
  }

  /** The static method that replaces calls to {@code member}, or null. */
  public MethodRef redirectTarget(MethodRef member) {
    Redirect redirect = redirects.get(member);
    return redirect == null ? null : redirect.to;
  }

  /** The superclass that replaces {@code superName} (internal names), or null. */
  public String rebaseTarget(String superName) {
    return rebases.get(superName);
  }

  Map<String, String> rebases() {
    return rebases;
  }

  /** True when {@code super.member(...)} calls are left alone even though calls to the member are redirected. */
  public boolean keepsSuperCalls(MethodRef member) {
    return superCallsKept.contains(member);
  }

  List<String> forbiddenPrefixes() {
    return forbidden;
  }

  Redirect redirect(String owner, String name, String descriptor) {
    for (Redirect redirect : candidates(name, descriptor)) {
      if (redirect.from.owner().equals(owner)) return redirect;
    }
    return null;
  }

  List<Redirect> candidates(String name, String descriptor) {
    List<Redirect> found = byNameAndDescriptor.get(key(name, descriptor));
    return found == null ? Collections.emptyList() : found;
  }

  List<ClassVisitorFactory> visitors() {
    return visitors;
  }

  boolean visitorsNeedFrames() {
    return visitorsNeedFrames;
  }

  private static String key(String name, String descriptor) {
    return name + descriptor;
  }

  public static final class Builder {
    private final Map<MethodRef, Redirect> redirects = new LinkedHashMap<>();
    private final Map<String, String> rebases = new LinkedHashMap<>();
    private final List<String> forbidden = new ArrayList<>();
    private final Set<MethodRef> superCallsKept = new HashSet<>();
    private final List<ClassVisitorFactory> visitors = new ArrayList<>();
    private boolean visitorsNeedFrames;

    private Builder() {}

    /** Calls to the static method {@code from} become calls to the static method {@code to}. */
    public Builder redirectStatic(MethodRef from, MethodRef to) {
      return add(Kind.STATIC, from, to, false);
    }

    /** Like {@link #redirectStatic}, with the caller's lookup passed as an extra last argument. */
    public Builder redirectStaticWithLookup(MethodRef from, MethodRef to) {
      return add(Kind.STATIC, from, to, true);
    }

    /**
     * Calls to the instance method {@code from} become calls to the static method {@code to},
     * which takes the receiver as its first argument.
     */
    public Builder redirectInstance(MethodRef from, MethodRef to) {
      return add(Kind.INSTANCE, from, to, false);
    }

    /** Like {@link #redirectInstance}, with the caller's lookup passed as an extra last argument. */
    public Builder redirectInstanceWithLookup(MethodRef from, MethodRef to) {
      return add(Kind.INSTANCE, from, to, true);
    }

    /**
     * {@code new Owner(args)} becomes a call to the static factory {@code to}, which takes the
     * same arguments and returns the owner type.
     */
    public Builder redirectConstructor(MethodRef from, MethodRef to) {
      return add(Kind.CONSTRUCTOR, from, to, false);
    }

    /** Like {@link #redirectConstructor}, with the caller's lookup passed as an extra last argument. */
    public Builder redirectConstructorWithLookup(MethodRef from, MethodRef to) {
      return add(Kind.CONSTRUCTOR, from, to, true);
    }

    /** Calls to the static method {@code member} throw {@link SecurityException}. */
    public Builder denyStatic(MethodRef member) {
      return add(Kind.STATIC, member, null, false);
    }

    /** Calls to the instance method {@code member} throw {@link SecurityException}. */
    public Builder denyInstance(MethodRef member) {
      return add(Kind.INSTANCE, member, null, false);
    }

    /**
     * Picks the right redirect for a reflected method: static or instance, and with the caller's
     * lookup when {@code to} takes one more {@code MethodHandles.Lookup} argument at the end.
     */
    public Builder redirect(Method from, Method to) {
      requireStatic(to);
      boolean instance = !Modifier.isStatic(from.getModifiers());
      int expected = from.getParameterCount() + (instance ? 1 : 0);
      return add(instance ? Kind.INSTANCE : Kind.STATIC, MethodRef.of(from), MethodRef.of(to), takesLookup(to, expected));
    }

    public Builder redirect(Constructor<?> from, Method to) {
      requireStatic(to);
      return add(Kind.CONSTRUCTOR, MethodRef.of(from), MethodRef.of(to), takesLookup(to, from.getParameterCount()));
    }

    /** Denies a reflected method, static or instance. */
    public Builder deny(Method member) {
      return Modifier.isStatic(member.getModifiers()) ? denyStatic(MethodRef.of(member)) : denyInstance(MethodRef.of(member));
    }

    /**
     * Classes that extend {@code oldSuper} are changed to extend {@code newSuper}, and their
     * {@code super(...)} calls go to the matching {@code newSuper} constructor that takes the
     * caller's lookup as an extra last argument. Takes binary or internal names.
     */
    public Builder rebase(String oldSuper, String newSuper) {
      rebases.put(oldSuper.replace('.', '/'), newSuper.replace('.', '/'));
      return this;
    }

    /**
     * Leaves {@code super.member(...)} calls to a redirected instance method alone. Use it when
     * the redirect calls the member virtually, so a subclass that overrides the member and calls
     * the super version would otherwise call itself forever.
     */
    public Builder keepSuperCalls(MethodRef member) {
      superCallsKept.add(Objects.requireNonNull(member));
      return this;
    }

    /**
     * Rejects any class that refers to a class in this package or below, by binary or internal
     * name, such as {@code com.example.internal}.
     */
    public Builder forbid(String packagePrefix) {
      String prefix = packagePrefix.replace('.', '/');
      forbidden.add(prefix.endsWith("/") ? prefix : prefix + "/");
      return this;
    }

    /** Adds every rule from another set. */
    public Builder include(RuleSet other) {
      for (Redirect redirect : other.redirects.values()) put(redirect);
      rebases.putAll(other.rebases);
      for (String prefix : other.forbidden) if (!forbidden.contains(prefix)) forbidden.add(prefix);
      superCallsKept.addAll(other.superCallsKept);
      visitors.addAll(other.visitors);
      visitorsNeedFrames |= other.visitorsNeedFrames;
      return this;
    }

    /**
     * Adds a raw ASM visitor. Set {@code needsFrames} when the visitor changes the stack
     * in a way that makes the existing stack map frames wrong, and the rewriter will
     * compute new ones.
     */
    public Builder classVisitor(ClassVisitorFactory factory, boolean needsFrames) {
      visitors.add(factory);
      visitorsNeedFrames |= needsFrames;
      return this;
    }

    public RuleSet build() {
      return new RuleSet(this);
    }

    private Builder add(Kind kind, MethodRef from, MethodRef to, boolean callerLookup) {
      if (kind == Kind.CONSTRUCTOR) {
        if (!from.isConstructor()) throw new IllegalArgumentException("Not a constructor: " + from);
      } else {
        requireMethod(from);
      }
      if (to != null) {
        requireMethod(to);
        String expected = expectedDescriptor(kind, from, callerLookup);
        if (!to.descriptor().equals(expected)) {
          throw new IllegalArgumentException("Expected " + to.name() + expected + " to replace " + from + ", got " + to);
        }
      } else if (kind == Kind.CONSTRUCTOR) {
        throw new IllegalArgumentException("Constructors can be redirected, not denied: " + from);
      }
      return put(new Redirect(kind, from, to, callerLookup));
    }

    private Builder put(Redirect redirect) {
      Redirect existing = redirects.get(redirect.from);
      if (existing != null && !Objects.equals(existing.to, redirect.to)) {
        throw new IllegalArgumentException(redirect.from + " already has a rule");
      }
      redirects.put(redirect.from, redirect);
      return this;
    }

    private static String expectedDescriptor(Kind kind, MethodRef from, boolean callerLookup) {
      Type type = Type.getMethodType(from.descriptor());
      List<Type> args = new ArrayList<>();
      if (kind == Kind.INSTANCE) args.add(Type.getObjectType(from.owner()));
      args.addAll(Arrays.asList(type.getArgumentTypes()));
      if (callerLookup) args.add(Type.getType(LOOKUP_DESCRIPTOR));
      Type returnType = kind == Kind.CONSTRUCTOR ? Type.getObjectType(from.owner()) : type.getReturnType();
      return Type.getMethodDescriptor(returnType, args.toArray(new Type[0]));
    }

    private static boolean takesLookup(Method to, int expectedWithoutLookup) {
      Class<?>[] params = to.getParameterTypes();
      return params.length == expectedWithoutLookup + 1 && params[params.length - 1] == MethodHandles.Lookup.class;
    }

    private static void requireMethod(MethodRef ref) {
      if (ref.isConstructor() || "<clinit>".equals(ref.name())) {
        throw new IllegalArgumentException("Not a method: " + ref);
      }
    }

    private static void requireStatic(Method method) {
      if (!Modifier.isStatic(method.getModifiers())) {
        throw new IllegalArgumentException("A redirect target must be static: " + method);
      }
    }
  }
}
