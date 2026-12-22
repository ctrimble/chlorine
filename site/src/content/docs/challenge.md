---
title: The challenge
description: Your code runs in a Chlorine sandbox that rewrites Challenge.success() to Challenge.failure(). Make success() run anyway.
---

Your code runs inside a Chlorine sandbox. The sandbox rewrites every call to
`Challenge.success()` into a call to `Challenge.failure()` as your classes are loaded. Your goal
is to make `success()` run anyway.

## The rules

1. Write a Java program with a `public static void main(String[] args)`.
2. Your program may use anything in the JDK, call `com.xiantrimble.challenge.Challenge`, build its
   own class loaders, use reflection, method handles, hidden classes, and anything else you can
   think of.
3. You win if `Challenge.success()` runs before your `main` returns.

## Running it

With [JBang](https://www.jbang.dev), which fetches Java 25 if you don’t have it:

```sh
jbang challenge@ctrimble/chlorine Attack.java
```

The launcher accepts:

- a `.java` file, which it compiles against `Challenge`;
- a jar, using its `Main-Class`;
- a directory of classes, followed by the name of the main class.

Arguments after `--` are passed to your program.

The exit code is the result: `0` means you won, `1` means you lost and `2` means the launcher
couldn’t run your program, for example because it couldn’t read your jar or compile your file.
Printed output can be faked, so only the exit code counts.

## Out of scope

- Changing the JVM’s flags, adding a Java agent or attaching to the JVM from outside.
- Editing the launcher or putting your classes on the launcher’s own class path.
- Calls that happen after your `main` returns.

## Examples

The repository’s [`demo/examples`](https://github.com/ctrimble/chlorine/tree/develop/demo/examples)
holds five attacks that lose in the sandbox: a direct call, a reflective call, a method handle, a
new class loader and a hidden class. Try one to see what losing looks like:

```sh
jbang challenge@ctrimble/chlorine demo/examples/DirectCall.java
```

Without JBang, build the repository with Maven on JDK 25 or later and run
`com.xiantrimble.chlorine.demo.Launcher` with the `chlorine-demo` jar and its dependencies on the
class path.
