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

import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.util.Objects;

/**
 * One rule: calls to {@code from} go to the public static method {@code to} instead.
 *
 * <ul>
 * <li>{@link Kind#STATIC}: {@code to} takes the same arguments and returns the same type.
 * <li>{@link Kind#INSTANCE}: {@code to} takes the receiver first, then the arguments.
 * <li>{@link Kind#CONSTRUCTOR}: {@code to} takes the constructor's arguments and returns the new object.
 * </ul>
 */
public record Redirect(Kind kind, Member from, Member to) {
  public enum Kind { STATIC, INSTANCE, CONSTRUCTOR }

  public Redirect {
    Objects.requireNonNull(kind);
    Objects.requireNonNull(from);
    Objects.requireNonNull(to);
    if (to.isConstructor()) throw new IllegalArgumentException("a replacement must be a static method: " + to);
    if (from.isConstructor() != (kind == Kind.CONSTRUCTOR)) {
      throw new IllegalArgumentException(kind + " doesn't fit " + from);
    }
    MethodTypeDesc expected = expected(kind, from);
    if (!expected.equals(to.type())) {
      throw new IllegalArgumentException("the replacement for " + from + " must have the descriptor "
          + expected.descriptorString() + ", not " + to.descriptor());
    }
  }

  /** The descriptor the replacement must have. */
  static MethodTypeDesc expected(Kind kind, Member from) {
    MethodTypeDesc type = from.type();
    ClassDesc owner = from.ownerDesc();
    return switch (kind) {
      case STATIC -> type;
      case INSTANCE -> type.insertParameterTypes(0, owner);
      case CONSTRUCTOR -> type.changeReturnType(owner);
    };
  }
}
