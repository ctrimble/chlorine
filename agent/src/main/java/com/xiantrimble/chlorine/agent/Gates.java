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
import java.util.HashMap;
import java.util.Map;

/**
 * The JDK members that reach code by name, and the {@link Gate} methods that stand in for them.
 * The agent can't change the JDK's own classes, so instead it rewrites calls to these members in
 * every class it sees, the same way the class loader version's sandbox does.
 *
 * <p>Everything here is named by class-file descriptors, so nothing is loaded while a class is
 * being rewritten.
 */
final class Gates {
  private Gates() {}

  static final String GATE = "com/xiantrimble/chlorine/agent/Gate";
  static final ClassDesc CD_GATE = ClassDesc.ofInternalName(GATE);

  private static final String OBJECT = "Ljava/lang/Object;";
  private static final String OBJECTS = "[Ljava/lang/Object;";
  private static final String CLASS = "Ljava/lang/Class;";
  private static final String STRING = "Ljava/lang/String;";
  private static final String METHOD = "Ljava/lang/reflect/Method;";
  private static final String CONSTRUCTOR = "Ljava/lang/reflect/Constructor;";
  private static final String ACCESSIBLE = "Ljava/lang/reflect/AccessibleObject;";
  private static final String LOOKUP = "Ljava/lang/invoke/MethodHandles$Lookup;";
  private static final String HANDLE = "Ljava/lang/invoke/MethodHandle;";
  private static final String METHOD_TYPE = "Ljava/lang/invoke/MethodType;";
  private static final String CALL_SITE = "Ljava/lang/invoke/CallSite;";
  private static final String OPTIONS = "[Ljava/lang/invoke/MethodHandles$Lookup$ClassOption;";

  /**
   * One JDK member and the Gate method for it.
   *
   * @param gateName the Gate method's name
   * @param gateDescriptor its descriptor without the caller's lookup: the member's arguments,
   *     with the receiver first for an instance method
   * @param withCaller whether the Gate method also takes the caller's lookup, last. Such a Gate
   *     method has an overload without it, for method handles, which uses the public lookup.
   * @param staticMember whether the JDK member is static
   */
  record Entry(String gateName, String gateDescriptor, boolean withCaller, boolean staticMember) {
    /** The descriptor a rewritten call uses. */
    MethodTypeDesc callType() {
      MethodTypeDesc type = MethodTypeDesc.ofDescriptor(gateDescriptor);
      return withCaller ? type.insertParameterTypes(type.parameterCount(), ClassDesc.ofDescriptor(LOOKUP)) : type;
    }

    /** The descriptor a rewritten method handle constant uses. */
    MethodTypeDesc handleType() {
      return MethodTypeDesc.ofDescriptor(gateDescriptor);
    }
  }

  /** Every gated member, by owner, name and descriptor. */
  private static final Map<String, Entry> ENTRIES = new HashMap<>();

  /** Gated members that a call site reaches only through a JDK owner; others go to {@link Gate#resolveVirtual}. */
  static final String RESOLVE_CONSTANT = "resolveConstantDesc";
  static final String RESOLVE_CALL_SITE = "resolveCallSiteDesc";

  static {
    // reflection: these check access against the caller, so the caller's lookup comes along
    caller("java/lang/reflect/Method", "invoke", "(" + OBJECT + OBJECTS + ")" + OBJECT, METHOD, "invoke");
    caller("java/lang/reflect/Constructor", "newInstance", "(" + OBJECTS + ")" + OBJECT, CONSTRUCTOR, "newInstance");
    caller("java/lang/Class", "newInstance", "()" + OBJECT, CLASS, "newInstance");
    callerStatic("java/lang/reflect/InvocationHandler", "invokeDefault",
        "(" + OBJECT + METHOD + OBJECTS + ")" + OBJECT, "invokeDefault");
    for (String owner : new String[] {"java/lang/reflect/AccessibleObject", "java/lang/reflect/Executable",
        "java/lang/reflect/Method", "java/lang/reflect/Constructor", "java/lang/reflect/Field"}) {
      caller(owner, "setAccessible", "(Z)V", ACCESSIBLE, "setAccessible");
      caller(owner, "trySetAccessible", "()Z", ACCESSIBLE, "trySetAccessible");
      callerStatic(owner, "setAccessible", "([" + ACCESSIBLE + "Z)V", "setAccessible");
    }
    callerStatic("java/lang/invoke/MethodHandles", "privateLookupIn", "(" + CLASS + LOOKUP + ")" + LOOKUP,
        "privateLookupIn");

    // method handles: the lookup is the receiver, so nothing more is needed
    String lookup = "java/lang/invoke/MethodHandles$Lookup";
    plain(lookup, "findStatic", "(" + CLASS + STRING + METHOD_TYPE + ")" + HANDLE, LOOKUP, "findStatic");
    plain(lookup, "findVirtual", "(" + CLASS + STRING + METHOD_TYPE + ")" + HANDLE, LOOKUP, "findVirtual");
    plain(lookup, "findSpecial", "(" + CLASS + STRING + METHOD_TYPE + CLASS + ")" + HANDLE, LOOKUP, "findSpecial");
    plain(lookup, "findConstructor", "(" + CLASS + METHOD_TYPE + ")" + HANDLE, LOOKUP, "findConstructor");
    plain(lookup, "bind", "(" + OBJECT + STRING + METHOD_TYPE + ")" + HANDLE, LOOKUP, "bind");
    plain(lookup, "unreflect", "(" + METHOD + ")" + HANDLE, LOOKUP, "unreflect");
    plain(lookup, "unreflectSpecial", "(" + METHOD + CLASS + ")" + HANDLE, LOOKUP, "unreflectSpecial");
    plain(lookup, "unreflectConstructor", "(" + CONSTRUCTOR + ")" + HANDLE, LOOKUP, "unreflectConstructor");

    // classes defined from bytes that no transformer sees
    plain(lookup, "defineHiddenClass", "([BZ" + OPTIONS + ")" + LOOKUP, LOOKUP, "defineHiddenClass");
    plain(lookup, "defineHiddenClassWithClassData", "([B" + OBJECT + "Z" + OPTIONS + ")" + LOOKUP, LOOKUP,
        "defineHiddenClassWithClassData");

    // constant descriptions resolve to method handles
    String constant = "Ljava/lang/constant/ConstantDesc;";
    String handleDesc = "Ljava/lang/constant/MethodHandleDesc;";
    plain("java/lang/constant/ConstantDesc", RESOLVE_CONSTANT, "(" + LOOKUP + ")" + OBJECT, constant, "resolveConstantDesc");
    for (String owner : new String[] {"java/lang/constant/MethodHandleDesc", "java/lang/constant/DirectMethodHandleDesc"}) {
      plain(owner, RESOLVE_CONSTANT, "(" + LOOKUP + ")" + OBJECT, constant, "resolveConstantDesc");
      plain(owner, RESOLVE_CONSTANT, "(" + LOOKUP + ")" + HANDLE, handleDesc, "resolveMethodHandleDesc");
    }
    plain("java/lang/constant/DynamicConstantDesc", RESOLVE_CONSTANT, "(" + LOOKUP + ")" + OBJECT, constant,
        "resolveConstantDesc");
    plain("java/lang/constant/DynamicCallSiteDesc", RESOLVE_CALL_SITE, "(" + LOOKUP + ")" + CALL_SITE,
        "Ljava/lang/constant/DynamicCallSiteDesc;", "resolveCallSiteDesc");
  }

  private static void caller(String owner, String name, String descriptor, String receiver, String gateName) {
    put(owner, name, descriptor, new Entry(gateName, withReceiver(receiver, descriptor), true, false));
  }

  private static void callerStatic(String owner, String name, String descriptor, String gateName) {
    put(owner, name, descriptor, new Entry(gateName, descriptor, true, true));
  }

  private static void plain(String owner, String name, String descriptor, String receiver, String gateName) {
    put(owner, name, descriptor, new Entry(gateName, withReceiver(receiver, descriptor), false, false));
  }

  private static String withReceiver(String receiver, String descriptor) {
    return "(" + receiver + descriptor.substring(1);
  }

  private static void put(String owner, String name, String descriptor, Entry entry) {
    ENTRIES.put(key(owner, name, descriptor), entry);
  }

  /** The Gate method for this member, or null when it isn't gated. */
  static Entry entry(String owner, String name, String descriptor) {
    return ENTRIES.get(key(owner, name, descriptor));
  }

  static boolean isGated(String owner, String name, String descriptor) {
    return ENTRIES.containsKey(key(owner, name, descriptor));
  }

  /**
   * True for a call to a method named like a constant description's resolve method, taking a
   * lookup and returning an object. Such a call on a class that isn't the JDK's own, or a super
   * call, may still run the JDK's code, so it goes to {@link Gate#resolveVirtual} or
   * {@link Gate#resolveSpecial}, which decide when the call runs.
   */
  static boolean isResolve(String name, String descriptor) {
    return (RESOLVE_CONSTANT.equals(name) || RESOLVE_CALL_SITE.equals(name))
        && descriptor.startsWith("(" + LOOKUP + ")") && descriptor.charAt(descriptor.length() - 1) == ';';
  }

  private static String key(String owner, String name, String descriptor) {
    return owner + "." + name + descriptor;
  }
}
