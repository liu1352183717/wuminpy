"""wumin.util — wumin 桥接层之上的 Android 便捷 API（普通 Python 源码）。

通用模块：android、clipboard、context、device、events、files、intent、loader、
record、resources、schedule、shared_buffer、shizuku。
自动化辅助：adapt、images。

已移除 ``env``（由 context 替代）与 ``notify``（通知统一走应用内服务通知）。

桥接内核留在 ``wumin``（Cython 的 bridge / proxy / jtypes / javaError 编在
libwuminpy.so 里）。使用方式：

    from wumin.util import android, device
    from wumin.util.files import read_text
"""
