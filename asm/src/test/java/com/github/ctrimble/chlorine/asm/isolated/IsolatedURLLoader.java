package com.github.ctrimble.chlorine.asm.isolated;

import java.net.URL;


import com.github.ctrimble.chlorine.asm.URLLoader;

public class IsolatedURLLoader
  implements URLLoader
{
	public String loadUrl(String spec) throws Exception {
		return new String(new URL(spec).openStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
	}
}
