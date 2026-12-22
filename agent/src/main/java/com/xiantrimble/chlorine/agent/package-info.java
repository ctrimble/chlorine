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
/**
 * A Java agent that applies redirect rules to every class the JVM loads, built on the JDK's
 * class-file API ({@code java.lang.classfile}).
 *
 * <p>Write the rules as {@link com.xiantrimble.chlorine.agent.AgentRules}, and start the JVM
 * with {@code -javaagent:chlorine-agent.jar=<class>}, where the class is a
 * {@code Supplier<AgentRules>}. See {@link com.xiantrimble.chlorine.agent.ChlorineAgent}.
 */
package com.xiantrimble.chlorine.agent;
