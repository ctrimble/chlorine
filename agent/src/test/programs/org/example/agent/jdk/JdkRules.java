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
package org.example.agent.jdk;

import java.util.function.Supplier;

import com.xiantrimble.chlorine.agent.AgentRules;
import com.xiantrimble.chlorine.agent.Member;

/** Sends URL.getHost, String.toUpperCase and Thread.getName to {@link JdkReplacements}. */
public class JdkRules implements Supplier<AgentRules> {
  @Override
  public AgentRules get() {
    String replacements = JdkReplacements.class.getName();
    return AgentRules.builder()
        .redirectInstance(Member.of("java.net.URL", "getHost", "()Ljava/lang/String;"),
            Member.of(replacements, "getHost", "(Ljava/net/URL;)Ljava/lang/String;"))
        .redirectInstance(Member.of("java.lang.String", "toUpperCase", "()Ljava/lang/String;"),
            Member.of(replacements, "upper", "(Ljava/lang/String;)Ljava/lang/String;"))
        .redirectInstance(Member.of("java.lang.Thread", "getName", "()Ljava/lang/String;"),
            Member.of(replacements, "threadName", "(Ljava/lang/Thread;)Ljava/lang/String;"))
        .build();
  }
}
