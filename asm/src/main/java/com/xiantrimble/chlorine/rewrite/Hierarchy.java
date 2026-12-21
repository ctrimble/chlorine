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

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Class hierarchy facts read straight from class files, so nothing is loaded while a class
 * is being rewritten.
 */
final class Hierarchy {

  /** Returned by {@link #declaringClass} when the answer depends on a class that can't be found. */
  static final String UNKNOWN = "?";

  static final String OBJECT = "java/lang/Object";

  private static final ClassInfo MISSING = new ClassInfo(null, new String[0], false, Map.of());

  private static final class ClassInfo {
    final String superName;
    final String[] interfaces;
    final boolean isInterface;
    /** Access flags by name and descriptor. */
    final Map<String, Integer> methods;

    ClassInfo(String superName, String[] interfaces, boolean isInterface, Map<String, Integer> methods) {
      this.superName = superName;
      this.interfaces = interfaces;
      this.isInterface = isInterface;
      this.methods = methods;
    }
  }

  private final ClassFileLocator locator;
  private final Map<String, ClassInfo> cache;
  private final String selfName;
  private final ClassInfo self;

  Hierarchy(ClassFileLocator locator) {
    this(locator, new ConcurrentHashMap<>(), null, null);
  }

  private Hierarchy(ClassFileLocator locator, Map<String, ClassInfo> cache, String selfName, ClassInfo self) {
    this.locator = locator;
    this.cache = cache;
    this.selfName = selfName;
    this.self = self;
  }

  /**
   * A view of this hierarchy that also knows the class being rewritten, whose class file may
   * not be anywhere the locator can find it yet, as when it is defined from bytes.
   */
  Hierarchy including(String internalName, byte[] classFile) {
    return new Hierarchy(locator, cache, internalName, read(classFile));
  }

  /**
   * Resolves a method reference the way the JVM does (JVMS 5.4.3.3 and 5.4.3.4) and returns the
   * internal name of the class that declares it: the class and its superclasses first, then the
   * maximally-specific superinterface method. Returns null when no class declares it, and
   * {@link #UNKNOWN} when a class on the way can't be found or no single superinterface method
   * is the one the JVM would pick.
   */
  String declaringClass(String owner, String name, String descriptor) {
    if (owner.startsWith("[")) owner = OBJECT;
    String member = name + descriptor;
    Deque<String> queue = new ArrayDeque<>();
    for (String type = owner; type != null; ) {
      ClassInfo info = info(type);
      if (info == MISSING) return UNKNOWN;
      if (info.methods.containsKey(member)) return type;
      for (String i : info.interfaces) queue.addLast(i);
      type = info.superName;
    }

    // Every superinterface, and the ones that declare a candidate method.
    Set<String> seen = new LinkedHashSet<>();
    List<String> candidates = new ArrayList<>();
    while (!queue.isEmpty()) {
      String type = queue.removeFirst();
      if (!seen.add(type)) continue;
      ClassInfo info = info(type);
      if (info == MISSING) return UNKNOWN;
      Integer access = info.methods.get(member);
      if (access != null && (access & (Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC)) == 0) candidates.add(type);
      for (String i : info.interfaces) queue.addLast(i);
    }
    if (candidates.isEmpty()) return null;

    List<String> maximal = new ArrayList<>();
    for (String candidate : candidates) {
      boolean shadowed = false;
      for (String other : candidates) {
        if (!other.equals(candidate) && extendsInterface(other, candidate)) {
          shadowed = true;
          break;
        }
      }
      if (!shadowed) maximal.add(candidate);
    }
    if (maximal.size() == 1) return maximal.get(0);
    List<String> concrete = new ArrayList<>();
    for (String candidate : maximal) {
      if ((info(candidate).methods.get(member) & Opcodes.ACC_ABSTRACT) == 0) concrete.add(candidate);
    }
    return concrete.size() == 1 ? concrete.get(0) : UNKNOWN;
  }

  /** True when interface {@code sub} extends {@code sup}, directly or not. */
  private boolean extendsInterface(String sub, String sup) {
    Deque<String> queue = new ArrayDeque<>(List.of(info(sub).interfaces));
    Set<String> seen = new HashSet<>();
    while (!queue.isEmpty()) {
      String type = queue.removeFirst();
      if (type.equals(sup)) return true;
      if (seen.add(type)) queue.addAll(List.of(info(type).interfaces));
    }
    return false;
  }

  /** The nearest common superclass, for frame computation. Falls back to Object. */
  String commonSuperClass(String a, String b) {
    if (a.equals(b)) return a;
    ClassInfo infoA = info(a);
    ClassInfo infoB = info(b);
    if (infoA == MISSING || infoB == MISSING || infoA.isInterface || infoB.isInterface) return OBJECT;
    Set<String> ancestors = new LinkedHashSet<>();
    for (String type = a; type != null; type = info(type).superName) {
      ancestors.add(type);
      if (info(type) == MISSING) return OBJECT;
    }
    for (String type = b; type != null; type = info(type).superName) {
      if (ancestors.contains(type)) return type;
      if (info(type) == MISSING) return OBJECT;
    }
    return OBJECT;
  }

  private ClassInfo info(String internalName) {
    if (internalName.equals(selfName)) return self;
    return cache.computeIfAbsent(internalName, n -> {
      byte[] bytes = locator.locate(n);
      return bytes == null ? MISSING : read(bytes);
    });
  }

  private static ClassInfo read(byte[] bytes) {
    ClassReader reader = new ClassReader(bytes);
    Map<String, Integer> methods = new HashMap<>();
    reader.accept(new ClassVisitor(Opcodes.ASM9) {
      @Override
      public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
        methods.put(name + descriptor, access);
        return null;
      }
    }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
    boolean isInterface = (reader.getAccess() & Opcodes.ACC_INTERFACE) != 0;
    return new ClassInfo(reader.getSuperName(), reader.getInterfaces(), isInterface, methods);
  }
}
