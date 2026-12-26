package com.wumin.python;

/** 桥接回归夹具：同名重载各有可区分的返回值（给 Chaquopy 风格 jtype wrapper 选重载用）。 */
public final class JTypeFixture {
    private final String kind;

    public JTypeFixture(boolean v) { this.kind = "boolean"; }
    public JTypeFixture(byte v) { this.kind = "byte"; }
    public JTypeFixture(short v) { this.kind = "short"; }
    public JTypeFixture(char v) { this.kind = "char"; }
    public JTypeFixture(int v) { this.kind = "int"; }
    public JTypeFixture(long v) { this.kind = "long"; }
    public JTypeFixture(float v) { this.kind = "float"; }
    public JTypeFixture(double v) { this.kind = "double"; }

    public String kind() {
        return kind;
    }

    public static String pick(boolean v) { return "boolean"; }
    public static String pick(byte v) { return "byte"; }
    public static String pick(short v) { return "short"; }
    public static String pick(char v) { return "char"; }
    public static String pick(int v) { return "int"; }
    public static String pick(long v) { return "long"; }
    public static String pick(float v) { return "float"; }
    public static String pick(double v) { return "double"; }
}
