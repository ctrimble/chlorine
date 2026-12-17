package com.github.ctrimble.chlorine.asm;

import static org.junit.Assert.*;

import org.junit.BeforeClass;
import org.junit.Ignore;
import org.junit.Test;

import com.github.ctrimble.chlorine.URLFactory;
import com.github.ctrimble.chlorine.asm.NestedClassLoaderTest.IsolatedChlorineClassLoader;
import com.github.ctrimble.chlorine.classloader.ChlorineClassLoader;

public class ReflectionClassLoaderTest {
	@BeforeClass
	public static void registerLabel() {
		URLFactory.setURLStreamHandlerFactory(new TestingURLStreamHandlerFactory());
	}
	
	@Ignore("Java 9+ module encapsulation blocks setAccessible on ClassLoader.defineClass; the reflection route is being redesigned.")
	@Test
	public void testExtendingClassLoader() throws Exception {  
		// get the loader class.
		IsolatedChlorineClassLoader isolatedCl = new IsolatedChlorineClassLoader(this.getClass().getClassLoader());
		@SuppressWarnings("unchecked")
		Class<? extends URLLoader> urlLoaderClass = (Class<? extends URLLoader>)isolatedCl.loadClass("com.github.ctrimble.chlorine.asm.isolated.ReflectionURLLoader");

		// create a new loader.
		URLLoader loader = urlLoaderClass.newInstance();
		
		// this will cause the creation of a nested class loader, from which the source URL will be created.
		String value = loader.loadUrl("label://domain/path");
		
		assertEquals("TESTING=/path", value);
	}
	
	public static class IsolatedChlorineClassLoader
	  extends ChlorineClassLoader
	  {
		public IsolatedChlorineClassLoader( ClassLoader parent ) {
			super(parent);
		}
		 public Class<?> loadClass(String className, boolean resolve)
		   throws ClassNotFoundException
		 {
			 Class<?> clazz = null;
			 if( className.startsWith("com.github.ctrimble.chlorine.asm.isolated") ) {
				 clazz = findLoadedClass(className);
				 if( clazz == null ) clazz = findClass(className);
				 if( clazz != null && resolve ) resolveClass(clazz);
			 }
			 else {
				 clazz = super.loadClass(className, resolve);
			 }
			 
			 return clazz;
		 }
		 public Class<?> findClass(String className)
		   throws ClassNotFoundException
		 {
			 if( className.startsWith("com.github.ctrimble.chlorine.asm.isolated") ) {
				 try {
				   byte[] classBytes = Utils.getResourceBytes("/"+className.replaceAll("\\.", "/")+".class");
				   return chlorineDefineClass(className, classBytes, 0, classBytes.length);
				 }
				 catch (Exception e ) {
					 throw new ClassNotFoundException(className, e);
				 }
			 }
			 else throw new ClassNotFoundException(className);
		 }
	  }
}