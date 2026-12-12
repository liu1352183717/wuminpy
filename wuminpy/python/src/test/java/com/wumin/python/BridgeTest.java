package com.wumin.python;


import android.os.Build;

public class BridgeTest {
    // ======== 静态字段 ========
    public static String staticString = "Initial Static";
    public static int staticInt = 100;

    // ======== 实例字段 ========
    public String instanceString = "Initial Instance";
    public int instanceInt = 200;
    public boolean instanceBool = false;

    // ======== 构造函数 ========
    public BridgeTest() {
        // 无参构造
//        String.format("Hello %s, score: %d", ["World", 100])
//        Build.getRadioVersion()
    }

    public BridgeTest(String initStr) {
        this.instanceString = initStr;
    }

    // ======== 静态方法 ========
    public static String getGreeting(String name) {
        return "Hello from Java, " + name + "!";
    }

    public static int add(int a, int b) {
        return a + b;
    }

    // ======== 实例方法 ========
    public String modifyAndReturn(String prefix) {
        this.instanceString = prefix + "_" + this.instanceString;
        return this.instanceString;
    }

    // ======== 异常测试 ========
    public void throwError() throws Exception {
        throw new Exception("这是一个来自 Java 层的测试异常！");
    }
}