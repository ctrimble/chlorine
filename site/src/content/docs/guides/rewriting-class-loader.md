---
title: Rewriting class loader
description: RewritingClassLoader is a URLClassLoader that applies a rule set to the classes it defines, without trapping them.
---

`RewritingClassLoader` is a `URLClassLoader` that applies a [rule set](/chlorine/guides/rules/) to
each class it defines. It is the light option: it rewrites code, but it doesn’t stop that code
from getting around the rules.

```java
ClassLoader loader = RewritingClassLoader.builder()
    .urls(appJar)
    .rules(rules)
    .isolate("com.example.app")
    .build();

Class<?> main = loader.loadClass("com.example.app.Main");
```

## Isolating packages

Like most class loaders, it asks its parent first, so a class the parent can load is the parent’s
copy and isn’t rewritten. `isolate(packages...)` names packages it loads itself, from its own URLs,
even when the parent has them. Classes in those packages, and their subpackages, are always
rewritten.

The builder also takes a `name` and a `parent` loader.

## What it doesn’t do

Code it loads can still create a class loader of its own, define classes from bytes, or use
reflection or method handles to reach code the rules never saw. When that matters, use the
[sandbox](/chlorine/guides/sandbox/).

## URLs

`UrlRules.urlFactory()` is a rule set that sends every `new URL(...)` in rewritten code to
`URLFactory`, so that code gets its URL stream handlers from a factory you set with
`URLFactory.setURLStreamHandlerFactory` instead of the JVM-wide handler table. Include it in your
rules to use it.
