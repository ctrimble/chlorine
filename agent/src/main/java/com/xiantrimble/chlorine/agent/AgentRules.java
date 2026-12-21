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
package com.xiantrimble.chlorine.agent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.xiantrimble.chlorine.agent.Redirect.Kind;

/**
 * The rules the agent applies. Built once and never changed: it is a record of immutable
 * collections, so code in the running program can't change it even through reflection.
 *
 * @param redirects the rules, by the member they redirect
 */
public record AgentRules(Map<String, Redirect> redirects) {
  public static final AgentRules EMPTY = new AgentRules(Map.of());

  public AgentRules {
    redirects = Map.copyOf(redirects);
  }

  public static Builder builder() {
    return new Builder();
  }

  public boolean isEmpty() {
    return redirects.isEmpty();
  }

  /** The rule for a call of this kind to this member, or null. */
  public Redirect redirectFor(Kind kind, String owner, String name, String descriptor) {
    Redirect redirect = redirects.get(key(owner, name, descriptor));
    return redirect != null && redirect.kind() == kind ? redirect : null;
  }

  /** True when some rule names a member with this owner, name and descriptor. */
  boolean mentions(String owner, String name, String descriptor) {
    return redirects.containsKey(key(owner, name, descriptor));
  }

  /** The internal names of the classes that declare a redirected method. */
  Set<String> owners() {
    return redirects.values().stream().map(r -> r.from().owner()).collect(Collectors.toUnmodifiableSet());
  }

  /** Every rule, in no particular order. */
  public List<Redirect> list() {
    return List.copyOf(redirects.values());
  }

  private static String key(String owner, String name, String descriptor) {
    return owner + "." + name + descriptor;
  }

  public static final class Builder {
    private final Map<String, Redirect> redirects = new LinkedHashMap<>();

    private Builder() {}

    /** Calls to the static method {@code from} call {@code to} instead. */
    public Builder redirectStatic(Member from, Member to) {
      return add(new Redirect(Kind.STATIC, from, to));
    }

    /** Calls to the instance method {@code from} call {@code to}, receiver first, instead. */
    public Builder redirectInstance(Member from, Member to) {
      return add(new Redirect(Kind.INSTANCE, from, to));
    }

    /** {@code new} calls to the constructor {@code from} call the factory {@code to} instead. */
    public Builder redirectConstructor(Member from, Member to) {
      return add(new Redirect(Kind.CONSTRUCTOR, from, to));
    }

    public Builder add(Redirect redirect) {
      Member from = redirect.from();
      Redirect previous = redirects.putIfAbsent(key(from.owner(), from.name(), from.descriptor()), redirect);
      if (previous != null) throw new IllegalArgumentException("two rules for " + from);
      return this;
    }

    public Builder include(AgentRules rules) {
      for (Redirect redirect : new ArrayList<>(rules.redirects().values())) add(redirect);
      return this;
    }

    public AgentRules build() {
      return new AgentRules(redirects);
    }
  }
}
