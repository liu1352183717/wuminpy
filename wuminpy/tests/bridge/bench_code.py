# 桥接微基准：在 App 内嵌解释器里执行（由 run_bench.py 通过 MCP / python_eval 下发）
#
# 输出一行 `BENCH_JSON={...}`，便于 PC 端解析。
# 计时口径：先热身 WARM 次，再连跑 N 次取平均，单位微秒/次。
import json
import time
import javabridge

from wumin import batch
from wumin.bridge import JavaClass
from wumin.proxy import JavaProxyMeta
from wumin.jtypes import jint, jdouble

WARM = 300
N = 20000

SystemClock = JavaClass("android.os.SystemClock")
Math = JavaClass("java.lang.Math")
ArrayList = JavaClass("java.util.ArrayList")
Point = JavaClass("android.graphics.Point")
Build = JavaClass("android.os.Build$VERSION")
String = JavaClass("java.lang.String")
StringBuilder = JavaClass("java.lang.StringBuilder")
Arrays = JavaClass("java.util.Arrays")
join_values = javabridge.new_array("java.lang.String", ["a", "b"])
ints100 = list(range(100))
ManyArgs = JavaClass("com.wumin.python.BridgeManyArgsFixture")
args40 = ["x"] * 40
ints4096 = list(range(4096))
chars4096 = ["中"] * 4096
Runnable = JavaClass("java.lang.Runnable")
batch_one = [(Math, "max", [1, 2])]
batch_eight = [(Math, "max", [i, i + 1]) for i in range(8)]
batch_sixty_four = [(Math, "max", [i, i + 1]) for i in range(64)]
jint_1 = jint(1)
jint_3 = jint(3)
jdouble_m1 = jdouble(-1.5)
bound_max = Math.max
bound_abs = Math.abs
fixed_max = javabridge.bind_static("java.lang.Math", "max", "(II)I")
fixed_abs = javabridge.bind_static("java.lang.Math", "abs", "(D)D")

class BenchCb(Runnable, metaclass=JavaProxyMeta):
    def run(self):
        return None

cbThread = JavaClass("java.lang.Thread")(BenchCb())

arr = ArrayList()
for _ in range(N * 2):
    arr.add("x")
builder = StringBuilder(N * 3 + WARM + 5000 + 1)


def measure(name, fn, n=N):
    # 跑两遍只取第二遍：第一遍时 ART 的解释器/JIT、我们自己的各类缓存、
    # 甚至 CPU 频率都还是冷的，混进来会把同一份调用的数字抬高一倍以上。
    for _ in range(WARM):
        fn()
    t0 = time.perf_counter()
    for _ in range(n):
        fn()
    t0 = time.perf_counter()
    for _ in range(n):
        fn()
    return name, round((time.perf_counter() - t0) / n * 1e6, 3)


results = [
    measure("static_noargs", lambda: SystemClock.elapsedRealtime()),   # 空静态调用
    measure("static_int2", lambda: Math.max(3, 7)),                    # 带参静态（2 int）
    measure("static_field", lambda: Build.SDK_INT),                    # 静态字段
    measure("instance_noargs", lambda: arr.size()),                    # 实例方法（无参）
    measure("instance_str", lambda: arr.contains("x")),                # 实例方法（字符串参数）
    measure("constructor", lambda: Point(1, 2)),                       # 构造对象
    measure("list_add", lambda: arr.add("y")),                         # 容器写入
    measure("object_return", lambda: ArrayList(), n=5000),             # 对象返回
    measure("static_float", lambda: Math.abs(-1.5)),                   # float 参数
    measure("static_jint_wrap", lambda: Math.max(jint_1, jint_3)),      # 显式 jint（预构造）
    measure("static_jint_fresh", lambda: Math.max(jint(1), jint(3))),   # 显式 jint（含工厂开销）
    measure("static_jdouble_wrap", lambda: Math.abs(jdouble_m1)),       # 显式 jdouble（预构造）
    measure("ctor_string", lambda: String("hello"), n=5000),           # 字符串构造
    measure("many_args_objects", lambda: ManyArgs.concat40(*args40), n=5000),  # 40 个对象参数
    measure("callback_run", lambda: cbThread.run(), n=5000),             # Java→Python 回调
    measure("batch_1", lambda: batch(batch_one)[0], n=5000),             # 单项批量
    measure("batch_8", lambda: batch(batch_eight), n=5000),              # 8 项批量
    measure("batch_64", lambda: batch(batch_sixty_four), n=500),
    measure("array_int_4096", lambda: javabridge.new_array("int", ints4096), n=500),
    measure("array_char_4096", lambda: javabridge.new_array("char", chars4096), n=500),
    measure("implicit_int_hash_100", lambda: Arrays.hashCode(ints100), n=3000),
    measure("varargs_array", lambda: String.join("/", join_values), n=2500),
    measure("varargs_expanded", lambda: String.join("/", "a", "b"), n=2500),
    # 与 static_int2 / static_float 使用相同的参数，分离类属性查找和显式签名的成本。
    measure("bound_int2", lambda: bound_max(3, 7)),
    measure("fixed_int2", lambda: fixed_max(3, 7)),
    measure("bound_float", lambda: bound_abs(-1.5)),
    measure("fixed_float", lambda: fixed_abs(-1.5)),
    # 放在末尾，避免不断增长的 builder 影响后续微基准。
    measure("stringbuilder_length", lambda: builder.length()),         # 安全的 StringBuilder 读路径
    measure("stringbuilder_append", lambda: builder.append("x"), n=5000),  # 简单参数追加
]

print("BENCH_JSON=" + json.dumps(dict(results)))
