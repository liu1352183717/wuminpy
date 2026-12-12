package com.example.test;

/**
 * Simple class used by the dynamic loader example.
 *
 * Build a normal jar:
 *   javac -d out com/example/test/Hello.java
 *   cd out && jar cvf testlib.jar com/
 *
 * Build a dex jar for Android when needed:
 *   d8 --output . testlib.jar
 *   jar cvf testlib_dex.jar classes.dex
 *
 * Put the jar beside 05_loader_jar_demo.py.
 */
public class Hello {

    private String name;
    private int version;

    public Hello() {
        this.name = "world";
        this.version = 1;
    }

    public Hello(String name) {
        this.name = name;
        this.version = 1;
    }

    public Hello(String name, int version) {
        this.name = name;
        this.version = version;
    }

    // ---- Instance methods ----

    public String sayHi(String from) {
        return "Hello " + name + " (v" + version + ") from " + from + "!";
    }

    public int add(int a, int b) {
        return a + b;
    }

    public String getName() {
        return name;
    }

    public int getVersion() {
        return version;
    }

    // ---- Static methods ----

    public static String greet() {
        return "Hello from com.example.test.Hello!";
    }

    public static String getPackage() {
        return "com.example.test";
    }

    // ---- Static fields ----

    public static final String TAG = "TestHello";
    public static final int CODE = 200;
}
