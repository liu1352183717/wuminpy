# -*- coding: utf-8 -*-
import datetime


def run(**kwargs):
    """获取当前设备系统时间，支持自定义格式"""
    fmt = kwargs.get("format", "%Y-%m-%d %H:%M:%S")
    try:
        now = datetime.datetime.now()
        return now.strftime(fmt)
    except Exception as e:
        return f"获取时间失败: {e}"
