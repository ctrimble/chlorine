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
import java.util.Objects;

import org.objectweb.asm.Type;

/**
 * A reference to a method or constructor, by owner, name and descriptor, the way it
 * appears in a class file.
 */
public final class MethodRef {
  public static final String CONSTRUCTOR = "<init>";

  private final String owner;
  private final String name;
  private final String descriptor;
  private final boolean ownerInterface;

  private MethodRef(String owner, String name, String descriptor, boolean ownerInterface) {
    this.owner = Objects.requireNonNull(owner, "owner").replace('.', '/');
    this.name = Objects.requireNonNull(name, "name");
    this.descriptor = Objects.requireNonNull(descriptor, "descriptor");
    this.ownerInterface = ownerInterface;
    Type.getMethodType(descriptor); // validates the descriptor
  }

  /**
   * @param owner the owner's binary name ({@code java.net.URL}) or internal name ({@code java/net/URL}).
   */
  public static MethodRef of(String owner, String name, String descriptor) {
    return new MethodRef(owner, name, descriptor, false);
  }

  public static MethodRef ofInterface(String owner, String name, String descriptor) {
    return new MethodRef(owner, name, descriptor, true);
  }

  public static MethodRef of(Class<?> owner, String name, String descriptor) {
    return new MethodRef(owner.getName(), name, descriptor, owner.isInterface());
  }

  public static MethodRef constructor(Class<?> owner, String descriptor) {
    return of(owner, CONSTRUCTOR, descriptor);
  }

  public static MethodRef of(Method method) {
    return of(method.getDeclaringClass(), method.getName(), Type.getMethodDescriptor(method));
  }

  public static MethodRef of(Constructor<?> constructor) {
    return constructor(constructor.getDeclaringClass(), Type.getConstructorDescriptor(constructor));
  }

  /** The owner's internal name, like {@code java/net/URL}. */
  public String owner() {
    return owner;
  }

  public String name() {
    return name;
  }

  public String descriptor() {
    return descriptor;
  }

  public boolean ownerInterface() {
    return ownerInterface;
  }

  public boolean isConstructor() {
    return CONSTRUCTOR.equals(name);
  }

  boolean sameMember(String owner, String name, String descriptor) {
    return this.owner.equals(owner) && this.name.equals(name) && this.descriptor.equals(descriptor);
  }

  @Override
  public boolean equals(Object o) {
    if (!(o instanceof MethodRef)) return false;
    MethodRef other = (MethodRef) o;
    return owner.equals(other.owner) && name.equals(other.name) && descriptor.equals(other.descriptor);
  }

  @Override
  public int hashCode() {
    return Objects.hash(owner, name, descriptor);
  }

  @Override
  public String toString() {
    return owner.replace('/', '.') + "." + name + descriptor;
  }
}
