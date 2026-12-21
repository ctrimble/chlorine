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
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.Objects;

/**
 * A method or constructor, named the way class files name it: the owner's internal name
 * ({@code java/net/URL}), the method name ({@code <init>} for a constructor) and its descriptor.
 * Rules match members by name, so a rule applies to every copy of a class whatever loader
 * defines it.
 *
 * @param owner the owner's internal name
 * @param name the method name
 * @param descriptor the method descriptor, such as {@code (Ljava/lang/String;)V}
 * @param ownerIsInterface whether the owner is an interface, which a call to it must say
 */
public record Member(String owner, String name, String descriptor, boolean ownerIsInterface) {
  public static final String CONSTRUCTOR = ConstantDescs.INIT_NAME;

  public Member {
    owner = Objects.requireNonNull(owner).replace('.', '/');
    Objects.requireNonNull(name);
    MethodTypeDesc.ofDescriptor(Objects.requireNonNull(descriptor)); // validates it
  }

  /** @param owner the owner's binary name ({@code java.net.URL}) or internal name */
  public static Member of(String owner, String name, String descriptor) {
    return new Member(owner, name, descriptor, false);
  }

  /** A member of an interface. */
  public static Member ofInterface(String owner, String name, String descriptor) {
    return new Member(owner, name, descriptor, true);
  }

  public static Member of(Class<?> owner, String name, String descriptor) {
    return new Member(owner.getName(), name, descriptor, owner.isInterface());
  }

  public static Member of(Method method) {
    MethodTypeDesc type = MethodTypeDesc.of(desc(method.getReturnType()), descs(method.getParameterTypes()));
    return of(method.getDeclaringClass(), method.getName(), type.descriptorString());
  }

  public static Member of(Constructor<?> constructor) {
    MethodTypeDesc type = MethodTypeDesc.of(ConstantDescs.CD_void, descs(constructor.getParameterTypes()));
    return of(constructor.getDeclaringClass(), CONSTRUCTOR, type.descriptorString());
  }

  public boolean isConstructor() {
    return CONSTRUCTOR.equals(name);
  }

  public ClassDesc ownerDesc() {
    return ClassDesc.ofInternalName(owner);
  }

  public MethodTypeDesc type() {
    return MethodTypeDesc.ofDescriptor(descriptor);
  }

  /** Two members are the same member whatever {@link #ownerIsInterface} says. */
  boolean sameAs(String owner, String name, String descriptor) {
    return this.owner.equals(owner) && this.name.equals(name) && this.descriptor.equals(descriptor);
  }

  @Override
  public String toString() {
    return owner.replace('/', '.') + "." + name + descriptor;
  }

  private static ClassDesc desc(Class<?> type) {
    return type.describeConstable().orElseThrow(() -> new IllegalArgumentException("can't describe " + type));
  }

  private static ClassDesc[] descs(Class<?>[] types) {
    ClassDesc[] descs = new ClassDesc[types.length];
    for (int i = 0; i < types.length; i++) descs[i] = desc(types[i]);
    return descs;
  }
}
