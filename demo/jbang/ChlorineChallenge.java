///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 25+
//JAVA_OPTIONS -XX:+DisableAttachMechanism
//DEPS org.ow2.asm:asm:9.11.1
//DEPS org.ow2.asm:asm-tree:9.11.1
//DEPS org.ow2.asm:asm-util:9.11.1
//DEPS org.ow2.asm:asm-analysis:9.11.1
//SOURCES ../../asm/src/main/java/com/xiantrimble/chlorine/rewrite/ClassFileLocator.java
//SOURCES ../../asm/src/main/java/com/xiantrimble/chlorine/rewrite/ClassResource.java
//SOURCES ../../asm/src/main/java/com/xiantrimble/chlorine/rewrite/ClassRewriter.java
//SOURCES ../../asm/src/main/java/com/xiantrimble/chlorine/rewrite/Hierarchy.java
//SOURCES ../../asm/src/main/java/com/xiantrimble/chlorine/rewrite/MethodRef.java
//SOURCES ../../asm/src/main/java/com/xiantrimble/chlorine/rewrite/RewriteException.java
//SOURCES ../../asm/src/main/java/com/xiantrimble/chlorine/rewrite/RewritingClassLoader.java
//SOURCES ../../asm/src/main/java/com/xiantrimble/chlorine/rewrite/RuleSet.java
//SOURCES ../../asm/src/main/java/com/xiantrimble/chlorine/rewrite/UrlRules.java
//SOURCES ../../asm/src/main/java/com/xiantrimble/chlorine/sandbox/Sandbox.java
//SOURCES ../../asm/src/main/java/com/xiantrimble/chlorine/sandbox/Seal.java
//SOURCES ../../asm/src/main/java/com/xiantrimble/chlorine/sandbox/SealRules.java
//SOURCES ../../asm/src/main/java/com/xiantrimble/chlorine/sandbox/SealedClassLoader.java
//SOURCES ../../asm/src/main/java/com/xiantrimble/chlorine/sandbox/SealedSecureClassLoader.java
//SOURCES ../../asm/src/main/java/com/xiantrimble/chlorine/sandbox/SealedURLClassLoader.java
//SOURCES ../../asm/src/main/java/com/xiantrimble/chlorine/sandbox/Sealing.java
//SOURCES ../../asm/src/main/java/com/xiantrimble/chlorine/sandbox/SharedPackageCheck.java
//SOURCES ../../asm/src/main/java/com/xiantrimble/chlorine/sandbox/VisibilityLoader.java
//SOURCES ../../core/src/main/java/com/xiantrimble/chlorine/URLFactory.java
//SOURCES ../../core/src/main/java/com/xiantrimble/chlorine/runtime/Denied.java
//SOURCES ../../core/src/main/java/com/xiantrimble/chlorine/runtime/Dispatch.java
//SOURCES ../../demo/src/main/java/com/xiantrimble/challenge/Challenge.java
//SOURCES ../../demo/src/main/java/com/xiantrimble/chlorine/demo/Launcher.java

/*
 *   Copyright 2026 Christian Trimble
 *
 *   Licensed under the Apache License, Version 2.0 (the "License");
 *   you may not use this file except in compliance with the License.
 *   You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 *   Unless required by applicable law or agreed to in writing, software
 *   distributed under the License is distributed on an "AS IS" BASIS,
 *   WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *   See the License for the specific language governing permissions and
 *   limitations under the License.
 */
import com.xiantrimble.chlorine.demo.Launcher;

/**
 * The chlorine challenge. Write a program whose main method makes
 * com.xiantrimble.challenge.Challenge.success() run, then:
 *
 *   jbang challenge@ctrimble/chlorine Attack.java
 *
 * See demo/README.md for the rules.
 */
public class ChlorineChallenge {
  public static void main(String[] args) {
    Launcher.main(args);
  }
}
