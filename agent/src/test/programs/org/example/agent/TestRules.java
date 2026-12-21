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
package org.example.agent;

import java.util.function.Supplier;

import com.xiantrimble.chlorine.agent.AgentRules;
import com.xiantrimble.chlorine.agent.Member;

/** Sends Target.success to Target.failure. */
public class TestRules implements Supplier<AgentRules> {
  @Override
  public AgentRules get() {
    String target = "org.example.sandbox.host.Target";
    return AgentRules.builder()
        .redirectStatic(Member.of(target, "success", "()V"), Member.of(target, "failure", "()V"))
        .build();
  }
}
