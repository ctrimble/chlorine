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

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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

  enum Kind { STATIC, INSTANCE, CONSTRUCTOR }

  static final class Redirect {
    final Kind kind;
    final MethodRef from;
    final MethodRef to;

    Redirect(Kind kind, MethodRef from, MethodRef to) {
      this.kind = kind;
      this.from = from;
      this.to = to;
    }
  }

  private final Map<MethodRef, Redirect> redirects;
  private final Map<String, List<Redirect>> byNameAndDescriptor;
  private final List<ClassVisitorFactory> visitors;
  private final boolean visitorsNeedFrames;

  private RuleSet(Builder builder) {
    this.redirects = Collections.unmodifiableMap(new LinkedHashMap<>(builder.redirects));
    Map<String, List<Redirect>> index = new LinkedHashMap<>();
    for (Redirect redirect : redirects.values()) {
      index.computeIfAbsent(key(redirect.from.name(), redirect.from.descriptor()), k -> new ArrayList<>()).add(redirect);
    }
    this.byNameAndDescriptor = index;
    this.visitors = Collections.unmodifiableList(new ArrayList<>(builder.visitors));
    this.visitorsNeedFrames = builder.visitorsNeedFrames;
  }

  public static Builder builder() {
    return new Builder();
  }

  /** Starts a builder with every rule in this set. */
  public Builder toBuilder() {
    Builder builder = new Builder();
    builder.redirects.putAll(redirects);
    builder.visitors.addAll(visitors);
    builder.visitorsNeedFrames = visitorsNeedFrames;
    return builder;
  }

  public boolean isEmpty() {
    return redirects.isEmpty() && visitors.isEmpty();
  }

  /** The methods and constructors whose call sites are redirected. */
  public Collection<MethodRef> redirectedMembers() {
    return redirects.keySet();
  }

  /** The static method that replaces calls to {@code member}, or null. */
  public MethodRef redirectTarget(MethodRef member) {
    Redirect redirect = redirects.get(member);
    return redirect == null ? null : redirect.to;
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
    private final List<ClassVisitorFactory> visitors = new ArrayList<>();
    private boolean visitorsNeedFrames;

    private Builder() {}

    /** Calls to the static method {@code from} become calls to the static method {@code to}. */
    public Builder redirectStatic(MethodRef from, MethodRef to) {
      requireMethod(from);
      requireMethod(to);
      if (!from.descriptor().equals(to.descriptor())) {
        throw new IllegalArgumentException("A static redirect needs matching descriptors: " + from + " -> " + to);
      }
      return add(new Redirect(Kind.STATIC, from, to));
    }

    /**
     * Calls to the instance method {@code from} become calls to the static method {@code to},
     * which takes the receiver as its first argument.
     */
    public Builder redirectInstance(MethodRef from, MethodRef to) {
      requireMethod(from);
      requireMethod(to);
      String expected = withReceiver(from);
      if (!to.descriptor().equals(expected)) {
        throw new IllegalArgumentException("Expected " + to.name() + expected + " to replace " + from + ", got " + to);
      }
      return add(new Redirect(Kind.INSTANCE, from, to));
    }

    /**
     * {@code new Owner(args)} becomes a call to the static factory {@code to}, which takes the
     * same arguments and returns the owner type.
     */
    public Builder redirectConstructor(MethodRef from, MethodRef to) {
      if (!from.isConstructor()) throw new IllegalArgumentException("Not a constructor: " + from);
      requireMethod(to);
      Type fromType = Type.getMethodType(from.descriptor());
      String expected = Type.getMethodDescriptor(Type.getObjectType(from.owner()), fromType.getArgumentTypes());
      if (!to.descriptor().equals(expected)) {
        throw new IllegalArgumentException("Expected " + to.name() + expected + " to replace " + from + ", got " + to);
      }
      return add(new Redirect(Kind.CONSTRUCTOR, from, to));
    }

    /** Picks the right redirect for a reflected method: static or instance. */
    public Builder redirect(Method from, Method to) {
      requireStatic(to);
      return Modifier.isStatic(from.getModifiers())
          ? redirectStatic(MethodRef.of(from), MethodRef.of(to))
          : redirectInstance(MethodRef.of(from), MethodRef.of(to));
    }

    public Builder redirect(Constructor<?> from, Method to) {
      requireStatic(to);
      return redirectConstructor(MethodRef.of(from), MethodRef.of(to));
    }

    /** Adds every rule from another set. */
    public Builder include(RuleSet other) {
      for (Redirect redirect : other.redirects.values()) add(redirect);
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

    private Builder add(Redirect redirect) {
      Redirect existing = redirects.get(redirect.from);
      if (existing != null && !existing.to.equals(redirect.to)) {
        throw new IllegalArgumentException(redirect.from + " already redirects to " + existing.to);
      }
      redirects.put(redirect.from, redirect);
      return this;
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

    private static String withReceiver(MethodRef from) {
      Type type = Type.getMethodType(from.descriptor());
      Type[] args = type.getArgumentTypes();
      Type[] withReceiver = new Type[args.length + 1];
      withReceiver[0] = Type.getObjectType(from.owner());
      System.arraycopy(args, 0, withReceiver, 1, args.length);
      return Type.getMethodDescriptor(type.getReturnType(), withReceiver);
    }
  }
}
