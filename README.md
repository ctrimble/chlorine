Chlorine
========

Chlorine rewrites method calls in Java code as the JVM loads it. You write
find-and-replace rules for method calls, and Chlorine applies them before the
code runs. It comes two ways:

- **A sandbox class loader.** Load code through it and that code is trapped:
  it can't get around the rules by creating its own class loaders, defining
  classes from bytes or using reflection and method handles.
- **A Java agent.** Start the JVM with it and the rules apply to every class
  the JVM loads, from any class loader.

The documentation, with guides to both and the Javadoc, is at
<https://ctrimble.github.io/chlorine/>.

Chlorine needs Java 25 or later. The build is tested on Java 25, the current
LTS, and Java 27, the newest release. The class loader version uses
[ASM](https://asm.ow2.io) 9; the agent uses only the JDK's own class-file API
(`java.lang.classfile`).

Modules
-------

| Module | Artifact | What it holds |
| --- | --- | --- |
| `core` | `com.xiantrimble.chlorine:chlorine-core` | The small runtime that rewritten code calls. |
| `asm` | `com.xiantrimble.chlorine:chlorine-asm` | Rules, the rewriting class loader and the sandbox. |
| `agent` | `com.xiantrimble.chlorine:chlorine-agent` | The Java agent. It depends on nothing outside the JDK. |
| `demo` | `com.xiantrimble.chlorine:chlorine-demo` | The success-or-failure challenge. |

Nothing is published yet. Build it with `mvn install` and depend on
`chlorine-asm` or `chlorine-agent` at `0.0.1-SNAPSHOT`.

### Which one to use

| | Sandbox | Agent |
| --- | --- | --- |
| Applies to | Code you load through it | Every class the JVM loads |
| Started by | Your program, at run time | `-javaagent`, or attaching to a running JVM |
| Reflection and method handles | Sealed: they land on the replacement | Sent through the agent's gate: they land on the replacement, JDK methods included |
| New class loaders and hidden classes | Rewritten through the sandbox | Every loader is rewritten, and hidden classes are rewritten before they are defined |
| Limits what code can see | Yes: only shared packages and `java.base` | No |
| Rule features | Redirect, deny, rebase, forbid, raw ASM | Redirect |

Rules
-----

The class loader and the sandbox take a `RuleSet`, which says which calls to change. Each rule names a method by its owner,
name and JVM descriptor:

```java
import com.xiantrimble.chlorine.rewrite.MethodRef;
import com.xiantrimble.chlorine.rewrite.RuleSet;

RuleSet rules = RuleSet.builder()
    // System.currentTimeMillis() becomes FixedClock.millis()
    .redirectStatic(
        MethodRef.of(System.class, "currentTimeMillis", "()J"),
        MethodRef.of(FixedClock.class, "millis", "()J"))
    // Calling System.exit(int) throws a SecurityException instead
    .denyStatic(MethodRef.of(System.class, "exit", "(I)V"))
    .build();
```

The builder can also:

- redirect instance methods and constructors to static methods
  (`redirectInstance`, `redirectConstructor`);
- change a class's superclass (`rebase`);
- reject any class that refers to a package (`forbid`);
- combine rule sets (`include`);
- add a raw ASM `ClassVisitor` for changes the rules can't express (`classVisitor`).

Rewriting class loader
----------------------

`RewritingClassLoader` is a `URLClassLoader` that applies a rule set to each
class it defines. It delegates to its parent first, so classes the parent can
load are not rewritten, except in packages you isolate:

```java
ClassLoader loader = RewritingClassLoader.builder()
    .urls(appJar)
    .rules(rules)
    .isolate("com.example.app")
    .build();
```

This is the light option. Code it loads can still create a loader of its own or
use reflection to reach code the rules never saw.

Sandbox
-------

`Sandbox` is the class loader to use when the loaded code shouldn't be able to
get around the rules. It applies your rules plus its own to every class it
loads:

```java
import com.xiantrimble.chlorine.sandbox.Sandbox;

Sandbox sandbox = Sandbox.builder()
    .classpath(Path.of("untrusted.jar"))
    .rules(rules)
    .share("com.example.api")
    .build();

Class<?> main = sandbox.loadClass("com.example.untrusted.Main");
```

What the sandbox does:

- **Class loaders:** a loader written inside the sandbox is changed to extend one
  of Chlorine's sealed loaders, and any parent it names is replaced with the
  sandbox's loader. Every class it defines is rewritten first.
- **Defining classes:** every `defineClass` call, `Lookup.defineClass` and
  hidden class goes through the rules first.
- **Reflection and method handles:** a reflective call or method handle for a
  redirected method lands on the replacement, and a denied one throws.
- **Visibility:** sandboxed code sees only the packages `java.base` exports, the
  packages you share and the Chlorine classes rewritten code calls. Reflection
  on any other class is denied.
- **Other ways to run code:** native libraries, starting processes, module
  layers, `ServiceLoader` and `ToolProvider` are denied, because each would run
  code the rules never see.

### Sharing packages

`share` lets sandboxed code call the host's classes in a package and its
subpackages. Shared classes are loaded by the host and are not rewritten, so a
shared class that loads classes for sandboxed code would let it out. By default
`build()` refuses a shared package that holds a class loader, creates one or
defines classes. That check reads class files, so it can't see shared code that
reaches a loader through reflection. To share code you trust anyway:

```java
Sandbox.builder()
    .share("com.example.plugins")
    .strictSharing(false)
    ...
```

### The host loader

Shared packages come from the loader that loaded Chlorine. To share classes
from another loader, such as a plugin or web application loader, name it:

```java
Sandbox.builder()
    .share("com.example.api")
    .hostLoader(pluginLoader)
    ...
```

The loader may hand out classes its parents defined; sandboxed code sees
whatever class the host loader returns for a shared name.

### What the sandbox doesn't cover

- **Fields:** Chlorine rewrites method calls and mediates class loading, not
  field reads and writes. Rules redirect methods, so reading or writing a field
  isn't redirected, and a shared or `java.base` class that exposes a public,
  mutable field (or a non-final `static`) can have it read and set from the
  sandbox. `setAccessible` and `privateLookupIn` stay sealed, so a class's
  private fields are still its own, and field reflection and field method
  handles only work on the sandbox's own classes, shared classes and
  `java.base`.
- **Shared code** is the host's own code and runs without the rules.
- **The host classpath:** classes that are also on the host's classpath can be
  reached there, so keep the sandbox's classpath off it.
- **The JVM itself:** Java agents, JVM flags, attaching to the running JVM and
  native code that is already loaded are outside Chlorine. Run the JVM with
  `-XX:+DisableAttachMechanism` when that matters.

Agent
-----

`chlorine-agent` is a `java.lang.instrument` agent. Its rules are an
`AgentRules`, which redirect static methods, instance methods and constructors
to public static methods, as `RuleSet` does:

```java
import java.util.function.Supplier;

import com.xiantrimble.chlorine.agent.AgentRules;
import com.xiantrimble.chlorine.agent.Member;

public class ClockRules implements Supplier<AgentRules> {
  @Override
  public AgentRules get() {
    return AgentRules.builder()
        .redirectStatic(
            Member.of(System.class, "currentTimeMillis", "()J"),
            Member.of(FixedClock.class, "millis", "()J"))
        .build();
  }
}
```

Start the JVM with the agent and the name of that class:

```
java -javaagent:chlorine-agent.jar=com.example.ClockRules -cp app.jar com.example.Main
```

The agent can also be attached to a running JVM, which loads it through
`agentmain`, and a program that holds an `Instrumentation` can call
`AgentInstaller.install(instrumentation, rules)`. Either way, classes that are
already loaded are rewritten too.

Started with `-javaagent` or attached, the agent first adds its own jar to the
boot class path, so code in any class loader can reach it. Because of that, the
JVM prints a warning that class sharing only covers boot classes.

What the agent does:

- **The redirected method itself:** when a class that declares a redirected
  method loads, the method's body is replaced with a call to its replacement.
  Whatever reaches the method lands on the replacement: direct calls,
  reflection, method handles, lambdas and copies of the class in new class
  loaders.
- **Call sites:** in every class it sees, calls to a redirected method are
  rewritten, so a call to an instance method goes to the replacement even when
  the receiver overrides it, and `new` of a redirected constructor calls its
  factory. A call through a subclass that inherits the method is rewritten too.
- **Constants:** method handle constants and bootstrap arguments that name a
  redirected member are rewritten, which covers method references.
- **Reflection, method handles and hidden classes:** calls to
  `Method.invoke`, `Constructor.newInstance`, `Class.newInstance`,
  `InvocationHandler.invokeDefault`, the `Lookup` methods that find or
  unreflect methods, `resolveConstantDesc` and `resolveCallSiteDesc` go to the
  agent's `Gate` class, which lands a redirected method on its replacement.
  `Lookup.defineHiddenClass` rewrites the class before the JVM defines it,
  since the JVM never shows hidden classes to agents.
- **JDK methods:** the JDK's own classes aren't changed. Their code can't call
  yours, and a new body would apply to the whole JVM: redirecting
  `String.length()` that way stops even a hello world from starting. A rule on
  a JDK method such as `URL.getHost()` instead changes every way other code
  reaches it, through the call sites, constants and gate above.
- **Replacements** are found through the loader that loaded the rules, so code
  in a class loader that can't see them, such as one with no parent, still
  reaches them.
- **Failing closed:** a method it can't rewrite safely throws `LinkageError`
  instead of running.

The rules are records of immutable collections, the agent keeps no reference
to its `Instrumentation`, and `setAccessible` and `privateLookupIn` are refused
on the agent's own classes, so the running program can't change them.

### What the agent doesn't cover

- **Fields:** like the sandbox, the agent rewrites method calls, not field
  reads and writes. It also doesn't limit reflection, so code can set another
  class's private fields with `setAccessible`. Keep state you need to protect
  in a named module that doesn't open its packages.
- **The JDK's own calls:** code inside the JDK still runs the real method.
  With a rule on `URL.getHost()`, `URL.equals` still compares the real hosts,
  and JDK code that calls methods for you, such as `java.beans.Expression` or
  `ServiceLoader` creating providers, reaches the original.
- **Overrides:** a call through a subclass that overrides a redirected method
  runs the override. Calls are matched through superclasses, not through
  interfaces.
- **Classes it can't find:** when a call might inherit a redirected method
  through a class whose class file can't be found, the method throws
  `LinkageError`. So does a method handle constant for `resolveConstantDesc`
  on a class that isn't the JDK's own.
- **Method references to reflection:** a reference such as `Method::invoke`
  checks access as `MethodHandles.publicLookup()` would, not as its caller.
- **`sun.misc.Unsafe`** can change any memory, the agent's included. Leave out
  the `jdk.unsupported` module, for example with `--limit-modules`, when that
  matters.
- **Replacements** must not call the method they replace, or the call comes
  back to the replacement.
- **Installing from code:** `AgentInstaller.install(instrumentation, rules)`
  leaves the agent in the loader that loaded it, so code in a loader that
  can't see it fails with `NoClassDefFoundError`. Only one set of rules can be
  installed in a JVM.
- **The JVM itself:** run it with `-XX:+DisableAttachMechanism` so no other
  agent can be attached, and `--illegal-native-access=deny` so code can't load
  native libraries.

The challenge
-------------

The `demo` module is a challenge: make `Challenge.success()` run inside a
sandbox that rewrites it to `Challenge.failure()`. With
[JBang](https://www.jbang.dev):

```
jbang challenge@ctrimble/chlorine Attack.java
```

[demo/README.md](demo/README.md) has the rules and five example attacks.

Building
--------

Building needs JDK 25 or later:

```
mvn install
```

The agent's jar is `agent/target/chlorine-agent-0.0.1-SNAPSHOT.jar`.

The project site is in [site/](site/README.md), and `mvn javadoc:aggregate`
writes the Javadoc to `target/reports/apidocs`.

License
-------

Apache License, Version 2.0. See [LICENSE](LICENSE).
