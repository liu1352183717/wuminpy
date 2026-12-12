// 文件: ComplexTest.java
package com.wumin.python;

public class ComplexTest {

    // 内部类：员工模型
    public static class Employee {
        public String name;
        public double salary;
        public Employee manager; // 嵌套对象

        public Employee(String name, double salary) {
            this.name = name;
            this.salary = salary;
        }

        public String getInfo() {
            return "员工: " + name + ", 薪水: " + salary +
                    (manager != null ? " (上级: " + manager.name + ")" : " (无上级)");
        }

        @Override
        public String toString() { return "[Employee: " + name + "]"; }
    }

    // 1. 测试方法重载 (Overloading)
    public String compute(int a, int b) { return "Integer 加法: " + (a + b); }
    public String compute(double a, double b) { return "Double 加法: " + (a + b); }
    public String compute(String a, String b) { return "String 拼接: " + a + b; }

    // 2. 测试复杂对象传递与嵌套访问
    public Employee promote(Employee emp, double bonus) {
        emp.salary += bonus;
        return emp; // 返回对象引用
    }

    // 3. 测试静态与实例的混合
    public static Employee createCEO(String name) {
        return new Employee(name, 1000000.0);
    }

    // 4. 测试数组/列表转换 (传入字节数组或处理)
    public int getDataLength(byte[] data) {
        return data != null ? data.length : 0;
    }
}