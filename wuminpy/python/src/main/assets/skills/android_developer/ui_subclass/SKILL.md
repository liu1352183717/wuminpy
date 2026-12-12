---
name: ui-subclass
description: UI 子类代理创建技能。教授如何使用 PythonSubclassFactory 动态创建 Android View 子类，拦截 onDraw、onTouch 等方法并交由 Python 处理。当需要自定义控件行为、实现动态 UI 逻辑时使用。
version: 1.0
---

# UI 子类代理技能

## 技能定位

本技能教会你如何通过 `com.wumin.python.PythonSubclassFactory` 动态创建 Android View 子类的代理对象，从而在
Python 端拦截并处理 `onDraw`、`onTouchEvent` 等回调方法。这使你无需编写 Java 代码即可实现自定义控件行为。

## 核心类与方法

### PythonSubclassFactory

位于 `com.wumin.python.PythonSubclassFactory`，提供静态方法用于创建子类代理。

| 方法签名                                                                                                                                                            | 说明     |
|-----------------------------------------------------------------------------------------------------------------------------------------------------------------|--------|
| `static Object createSubclass(String superClassName, String[] interfaceNames, String pyRef, String[] ctorTypeNames, Object[] ctorArgs, String[] methodsToHook)` | 创建代理对象 |

### 参数详解

| 参数               | 类型         | 说明                                                                   |
|------------------|------------|----------------------------------------------------------------------|
| `superClassName` | `String`   | 父类完整类名，如 `android.widget.TextView`。若为接口则自动以 `Object` 为父类。            |
| `interfaceNames` | `String[]` | 需要实现的接口名数组，可为 `null`。                                                |
| `pyRef`          | `String`   | Python 端的回调标识，通常传入 `str(id(self))` 或自定义字符串，用于在 Java 侧定位 Python 回调函数。 |
| `ctorTypeNames`  | `String[]` | 构造函数参数的类型签名数组，如 `["android.content.Context"]`。                       |
| `ctorArgs`       | `Object[]` | 传递给构造函数的参数值数组，需与 `ctorTypeNames` 顺序一致。                               |
| `methodsToHook`  | `String[]` | 需要拦截的方法名数组，如 `["onDraw", "onTouchEvent"]`。                           |

### 返回值

返回一个 `JavaObject`，代表创建好的代理对象。你可以像普通 View 一样将其添加到布局中。

## 使用步骤

### 1. 加载 PythonSubclassFactory 类

```python
from wumin.bridge import JavaClass
PythonSubclassFactory = JavaClass("com.wumin.python.PythonSubclassFactory")
```

### 2. 定义 Python 回调函数

在 Python 类中定义与拦截方法同名的函数，签名需匹配 Java 方法。

```python
class MyTextViewHandler:
    def __init__(self):
        self.ref_id = str(id(self))

    def onDraw(self, canvas):
        # canvas 是 android.graphics.Canvas 的 JavaObject
        print("onDraw called")
        # 可调用 super 方法继续原有绘制
        # 注意：调用 super 需要使用特殊方式（见后文）

    def onTouchEvent(self, event):
        # event 是 android.view.MotionEvent 的 JavaObject
        print(f"Touch at ({event.getX()}, {event.getY()})")
        return True  # 消费事件
```

### 3. 创建代理对象

```python
handler = MyTextViewHandler()
context = ...  # 获取 Android Context 对象

proxy = PythonSubclassFactory.createSubclass(
    "android.widget.TextView",           # 父类
    None,                                 # 接口
    handler.ref_id,                       # Python 回调标识
    ["android.content.Context"],          # 构造参数类型
    [context],                            # 构造参数值
    ["onDraw", "onTouchEvent"]            # 拦截方法列表
)
```

### 4. 将代理对象添加到界面

```python
# 假设已有父容器 parent_layout (如 LinearLayout)
parent_layout.addView(proxy)
```

### 调用父类方法（super）

在被拦截的方法中，如果需要调用原始的 Java 父类方法，可以使用 `PythonSubclassFactory.callSuper`：

```python
# 在回调函数中
def onDraw(self, canvas):
    # 执行自定义绘制
    # ...
    # 调用父类 onDraw
    PythonSubclassFactory.callSuper(
        self.proxy,                        # 代理对象引用
        "onDraw",                          # 方法名
        ["android.graphics.Canvas"],       # 参数类型
        [canvas]                           # 参数值
    )
```

### 完整示例：自定义 TextView

```python
from wumin.bridge import JavaClass

PythonSubclassFactory = JavaClass("com.wumin.python.PythonSubclassFactory")
Activity = JavaClass("android.app.Activity")
Color = JavaClass("android.graphics.Color")
Paint = JavaClass("android.graphics.Paint")

class CustomTextView:
    def __init__(self, context):
        self.context = context
        self.ref_id = str(id(self))
        self.proxy = None
        self.create_proxy()

    def create_proxy(self):
        self.proxy = PythonSubclassFactory.createSubclass(
            "android.widget.TextView",
            None,
            self.ref_id,
            ["android.content.Context"],
            [self.context],
            ["onDraw"]
        )
        self.proxy.setText("Hello from Python")
        self.proxy.setTextColor(Color.RED)

    def onDraw(self, canvas):
        # 先调用父类绘制文字
        PythonSubclassFactory.callSuper(
            self.proxy, "onDraw", ["android.graphics.Canvas"], [canvas]
        )
        # 自定义绘制：画一条横线
        paint = Paint()
        paint.setColor(Color.BLUE)
        paint.setStrokeWidth(5.0)
        canvas.drawLine(0, 50, self.proxy.getWidth(), 50, paint)

    def get_view(self):
        return self.proxy
```

### 注意事项

1. **线程要求**：所有 UI 相关操作必须在主线程执行。如果回调在非主线程触发，需使用
   `Activity.runOnUiThread`
   切换。

2. **对象生命周期**：代理对象持有 Python 回调的引用，确保 Python 对象在代理存活期间不被垃圾回收（通常将
   `self.proxy` 保存为成员变量即可）。

3. **方法签名匹配**：拦截的方法名必须与 Java 父类中的方法名完全一致，参数类型自动匹配（无需显式声明）。

4. **性能考虑**：频繁触发的回调（如 `onDraw`）应保持轻量，避免在 Python 端执行复杂计算。

5. **异常处理**：回调中抛出的异常会被 Java 侧捕获并记录到日志，不会导致应用崩溃，但可能导致 UI
   异常。建议在回调内部使用
   `try-except`。

### 常见问题

#### Q: 为什么我的回调没有被触发？

A: 检查 `methodsToHook` 数组是否包含正确的方法名，以及 Python 类中是否定义了同名方法。

#### Q: 如何拦截多个接口的方法？

A: 在 `interfaceNames` 参数中传入接口名数组，并在 Python 类中实现对应方法即可。

#### Q: 能否动态添加/移除拦截？

A: 不能。拦截列表在代理创建时固定，需要改变时请重新创建代理对象。

### 相关技能

- 如需了解底层桥接细节，请使用 `use_skill(skill_name="android_bridge")`。

- 如需排查回调异常，请使用 `use_skill(skill_name="troubleshooting")`。