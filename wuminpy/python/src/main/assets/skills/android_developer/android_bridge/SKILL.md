---
name: android-bridge
description: 底层 Java-Python 桥接核心技能。教授如何使用 javabridge、JavaClass、JavaObject 从 Python 调用任意 Java 类、方法、字段，包含类型映射、异常处理和完整代码模板。当需要调用未封装的 Java API 或理解桥接原理时使用。
version: 2.0
---

# Android 底层桥接技能

## 技能定位

本技能不重复列举上层封装类的具体方法，而是教会你如何从 Python 端调用 **任意** Java 代码，包括 Android
系统类、自定义工具类、第三方库等。  
你掌握后可以：

- 直接使用 `javabridge` 模块进行原生 JNI 调用
- 使用 `JavaClass` 将 Java 类映射为 Python 类
- 处理 Java 异常、对象引用和类型转换

## 核心模块速览

| 模块/类              | 作用                               | 导入使用                                          |
|-------------------|----------------------------------|-----------------------------------------------|
| `javabridge`      | C 扩展模块，提供底层 JNI 函数               | `import javabridge`                           |
| `JavaClass`       | 工厂函数，返回代表 Java 类的 Python 类对象     | `from wumin.bridge import JavaClass`          |
| `JavaObject`      | 包装 Java 对象引用，支持动态属性和方法调用         | `from wumin.bridge import JavaObject`         |
| `JavaError`       | Java 侧异常在 Python 中的表示            | `from wumin.javaError import JavaError`       |
| `JavaImportError` | Java 类加载失败时抛出                    | `from wumin.javaError import JavaImportError` |
| `JavaProxyMeta`   | 元类，用于创建 Java 接口/抽象类的 Python 子类代理 | `from wumin.proxy import JavaProxyMeta`       |
| `jtypes`          | Java 类型转换工具                      | `from wumin.jtypes import jint`               |

## 一、快速开始

### 加载 Java 类

```python
from wumin.bridge import JavaClass

# 加载任意 Java 类
String = JavaClass("java.lang.String")
ArrayList = JavaClass("java.util.ArrayList")
Toast = JavaClass("android.widget.Toast")
Build = JavaClass("android.os.Build")
```

### 调用静态方法 / 访问静态字段

```python
# 静态方法
result = String.valueOf(12345)          # 返回 Python str
model = Build.MODEL                     # 直接访问静态字段
```

### 实例化对象并调用实例方法

```python
list_obj = ArrayList()
list_obj.add("hello")
list_obj.add("world")
size = list_obj.size()                  # 返回 Python int
```

### 获取activity和context

```python
PythonUIActivity = JavaClass("com.wumin.ui.PythonUIActivity")
AppContext = JavaClass("com.wumin.core.AppContext")

def get_application_context():
    """返回全局 Application Context，不需要 UI，适合后台操作"""
    return AppContext.get()


def get_current_activity():
    """返回当前显示的 UI Activity（在 .ui.py 脚本中使用）"""
    try:
        from wumin.proxy import _get_current_script_id
        _current_script = threading.local()
        _current_script.script_id = _get_current_script_id()
        script_id = getattr(_current_script, 'script_id', None)
        if script_id:
            act = PythonUIActivity.getActivityForScript(script_id)
            if act:
                return act
    except:
        pass

    activity = PythonUIActivity.getCurrentActivity()
    if activity is None:
        raise RuntimeError("无法获取当前 Activity，请在 .ui.py 脚本中运行")
    return activity
```

### 在 UI 线程显示 Toast（需结合 Context）

```python
def _create_runnable(func):
    """创建 Java Runnable 代理，执行 Python 函数 func"""
    class _R(Runnable, metaclass=JavaProxyMeta):
        def run(self):
            func()
    return _R()

def run_on_ui_thread(func):
    """
    保证 func 在主线程执行。
    优先使用 Activity 的 runOnUiThread（性能更好），降级使用 Handler。
    """
    try:
        activity = get_current_activity()
        if activity:
            # 创建 Runnable 代理传入，避免直接传 lambda
            activity.runOnUiThread(_create_runnable(func))
            return
    except:
        pass

    # 降级：Activity 不存在时（如后台脚本），用 Handler 向主线程投递
    try:
        main_looper = Looper.getMainLooper()
        handler = Handler(main_looper)
        handler.post(_create_runnable(func))
    except Exception as e:
        print(f"[run_on_ui_thread] 无法调度到主线程: {e}")

def show_toast(text, duration=0):
    def _show():
        ctx = get_application_context()
        ToastJava.makeText(ctx, text, jint(duration)).show()
    run_on_ui_thread(_show)
    
show_toast("Hello World")
```

## 二、javabridge 模块原生函数

当 `JavaClass` 无法满足需求（如需要精确控制参数类型签名）时，可直接使用 `javabridge` 底层函数。

### 函数列表

| 函数                                                                             | 	说明                                                                             |
|--------------------------------------------------------------------------------|---------------------------------------------------------------------------------|
| `call_static(class, method, args_list)`                                        | 调用静态方法，`args_list` 是已转换好的 Python 列表                                             |
| `call_instance(ref, method, args_list)`                                        | 调用实例方法，`ref` 为 `"OBJREF:..."` 字符串                                               |
| `call_super(ref, method, args_list)`                                           | 在代理子类中调用父类原始方法                                                                  |
| `new_instance(class, args_list)`                                               | 创建新实例，返回 `JavaObject`                                                           |
| `get_field(obj_ref, class, field_name)`                                        | 获取字段值（静态或实例）                                                                    |
| `set_field(obj_ref, class, field_name, value)`                                 | 设置字段值                                                                           |
| `is_java_class(class_name)`                                                    | 检查类是否存在，返回 `bool`                                                               |
| `is_instance(obj, class_name)`                                                 | 检查对象是否为某类的实例，返回 `bool`                                                          |
| `create_subclass(super_class_name,interface_names,py_ref,values,methods_list)` | 内部使用，创建 Java 代理子类                                                               |
| `get_static_members(class_name)`                                               | 获取静态字段和方法名列表 `{ "fields": ["fieldName1", ...],"methods": ["methodName1", ...]}` |                                 
| `get_instance_members(class_name)`                                             | 获取静态字段和方法名列表 `{ "fields": ["fieldName1", ...],"methods": ["methodName1", ...]}` |                                 
| `release_object(ref_str)`                                                      | 通知 C++ 底层销毁 JNI GlobalRef                                                       |

### 示例：直接调用 `javabridge.call_static`

```python
import javabridge

# 注意：参数列表直接传递 Python 值，无需类型签名
result = javabridge.call_static("java.lang.System", "currentTimeMillis", [])
print(f"时间戳: {result}")  # 返回 Python int
```

## 三、`JavaClass` 深度使用

### 类属性缓存与性能

`JavaClass` 返回的类对象是全局单例，首次加载时会通过反射获取所有公共静态/实例成员名称并缓存，后续属性访问几乎零开销。

```python
# 多次调用返回同一类对象
cls1 = JavaClass("java.util.ArrayList")
cls2 = JavaClass("java.util.ArrayList")
assert cls1 is cls2  # True
```

### 访问静态字段

```python
Integer = JavaClass("java.lang.Integer")
max_val = Integer.MAX_VALUE   # 返回 Python int
```

### 设置静态字段

```python
# 假设有一个 Java 类: public static int debugLevel = 0;
SomeClass = JavaClass("com.example.SomeClass")
SomeClass.debugLevel = 5
```

### 实例方法调用

```python
File = JavaClass("java.io.File")
f = File("/sdcard/test.txt")
if not f.exists():
    f.createNewFile()
```

### 处理重载方法

`JavaClass` 会根据传入参数的数量和类型自动匹配最合适的重载方法，无需手动指定签名。

```python
String = JavaClass("java.lang.String")
s1 = String()                     # 调用 String()
s2 = String("hello")              # 调用 String(String)
s3 = String(['H','i'])            # 调用 String(char[])
```

### 检查实例类型

```python
String = JavaClass("java.lang.String")
if isinstance(some_obj, String):
    print("它是 String 的实例！")
```

## 四、JavaObject 详解

所有 Java 对象在 Python 端都被包装为 `JavaObject` 实例，它内部持有对象引用字符串 `ref`（格式 `"OBJREF:
className@hash"`）。

### 获取引用字符串

```python
obj = ArrayList()
ref_str = obj.ref
print(ref_str)  # "OBJREF:java.util.ArrayList@12345678"
```

### 手动传递引用

当需要将 Java 对象传递给另一个 Java 方法时，直接传递 `JavaObject` 即可，框架会自动处理。

```python
HashMap = JavaClass("java.util.HashMap")
map_obj = HashMap()
map_obj.put("key", "value")

# 传递给其他方法
someMethod(map_obj)
```

### 调用 `toString()` 和打印

```python
obj = ArrayList()
obj.add("item")
print(obj)        # 内部调用 toString()
str(obj)          # 显式转换
```

### 使用 `use_super=True` 调用父类方法

```python
# 在代理子类中使用
super_obj = JavaObject(ref, use_super=True)
super_obj.someMethod()  # 直接调用父类实现，绕过 Python 重写
```

## 五、异常处理

### 捕获 Java 异常

```python
from wumin.JavaError import JavaError

try:
    File = JavaClass("java.io.File")
    f = File("/invalid/path/")
    f.createNewFile()
except JavaError as e:
    print(f"Java 异常: {e}")
    # e 的字符串表示包含完整 Java 堆栈（如果 C 层配置了详细堆栈）
```

### 类不存在异常

```python
try:
    Unknown = JavaClass("com.example.NotExist")
except ImportError as e:
    print(e)  # Java Class not found: com.example.NotExist
```

## 六、类型转换规则

| Python 类型             | Java 类型                    | 说明                            |  
|-----------------------|----------------------------|-------------------------------|
| `int`                 | `int` / `long` / `Integer` | 根据数值范围自动选择 `Integer` 或 `Long` |
| `float`               | `double` / `Double`        |                               |
| `bool`                | `boolean` / `Boolean`      |                               |
| `str`                 | `java.lang.String`         |                               |
| `bytes` / `bytearray` | `byte[]`                   |                               |
| `list` / `tuple`      | `Object[]`                 | 递归转换每个元素                      |                       
| `JavaObject`          | 对应的 Java 对象引用              |                               |
| `None`                | `null`                     |                               |
| 代理子类实例                | 生成的 Java 代理对象              |                               |

**注意**：所有基本类型在 Java 侧返回时均被自动拆箱为 Python 对应类型，无需手动解析。

## 七、常用代码模板

### 模板 1：调用静态工具方法

```python
from wumin.bridge import JavaClass

def call_static_util(class_name, method_name, *args):
    cls = JavaClass(class_name)
    method = getattr(cls, method_name)
    return method(*args)

# 使用
result = call_static_util("android.text.TextUtils", "isEmpty", "hello")
```

### 模板 2：创建 Java 对象并调用链式方法

```python
AlertDialog = JavaClass("android.app.AlertDialog$Builder")
context = get_application_context()

builder = AlertDialog(context)
builder.setTitle("提示") \
       .setMessage("内容") \
       .setPositiveButton("确定", None) \
       .show()
```

### 模板 3：遍历 Java 集合

```python
ArrayList = JavaClass("java.util.ArrayList")
list_obj = ArrayList()
list_obj.add("A")
list_obj.add("B")

# 获取迭代器
iterator = list_obj.iterator()
while iterator.hasNext():
    item = iterator.next()
    print(item)
```

## 八、调试技巧

### 1. 打印类成员缓存（调试用）

```python
cls = JavaClass("java.util.ArrayList")
print("静态字段:", cls._static_fields)
print("静态方法:", cls._static_methods)
print("实例字段:", cls._instance_fields)
print("实例方法:", cls._instance_methods)
```

### 2. 查看 Java 异常完整堆栈

Java 异常抛出时，`JavaError` 的字符串表示已包含完整堆栈（取决于 C 层实现）。可打印到 stderr：

```python
except JavaError as e:
    import sys
    print(e, file=sys.stderr)
```

### 3. 检查对象实际类型

```python
obj = SomeFactory.create()
actual_class = obj.getClass().getName()
print(f"实际类型: {actual_class}")
```

### 4. 验证类是否存在

```python
import javabridge
if javabridge.is_java_class("com.example.MyClass"):
    print("类存在")
```

## 九、注意事项与最佳实践

1. UI 线程：所有 Android UI 操作必须在主线程执行，使用 `run_on_ui_thread` 包装。

2. 对象生命周期：`JavaObject` 在 Python 端被垃圾回收时，对应的 Java 对象引用也会被释放。如需长期持有，请在
   Python 端保持引用。

3. 类加载器：框架已配置使用正确的 ClassLoader，无需手动干预。

4. 性能优化：

    - 将频繁使用的 `JavaClass` 对象缓存为全局变量。

    - 避免在循环中重复创建相同的 `JavaClass` 实例（内部已有缓存）。

    - 方法调用结果会自动缓存方法包装器，重复调用零额外开销。

5. 线程安全：`javabridge` 模块内部会正确处理 GIL 和 JNI 线程附加，可在任意 Python 线程中调用 Java 方法。

6. 权限：调用需要权限的 Android API 前，确保已在 `AndroidManifest.xml` 中声明并动态申请。

## 十、相关技能

- 如需了解已封装好的上层 API（如 `AIAgentBridge`），请直接调用对应动态工具。

- 如需创建 UI 子类代理，请使用 `use_skill(skill_name="ui-subclass")`。

- 如需排查错误，请使用 `use_skill(skill_name="troubleshooting")`。
