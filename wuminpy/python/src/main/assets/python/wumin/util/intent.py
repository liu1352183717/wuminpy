"""Intent helpers for common Android actions."""

from __future__ import annotations

from wumin.bridge import JavaClass
from wumin.util import android


Intent = JavaClass("android.content.Intent")
Uri = JavaClass("android.net.Uri")
Settings = JavaClass("android.provider.Settings")


def view(uri: str):
    return Intent(Intent.ACTION_VIEW, Uri.parse(str(uri)))


def send_text(text: str, title: str = "Share"):
    intent = Intent(Intent.ACTION_SEND)
    intent.setType("text/plain")
    intent.putExtra(Intent.EXTRA_TEXT, str(text))
    return Intent.createChooser(intent, str(title))


def dial(number: str):
    return Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + str(number)))


def call(number: str):
    return Intent(Intent.ACTION_CALL, Uri.parse("tel:" + str(number)))


def sms(number: str, text: str = ""):
    intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + str(number)))
    if text:
        intent.putExtra("sms_body", str(text))
    return intent


def email(address: str, subject: str = "", body: str = ""):
    intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + str(address)))
    if subject:
        intent.putExtra(Intent.EXTRA_SUBJECT, str(subject))
    if body:
        intent.putExtra(Intent.EXTRA_TEXT, str(body))
    return intent


def app_settings(pkg: str | None = None):
    intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
    intent.setData(Uri.parse("package:" + str(pkg or android.package_name())))
    return intent


def launch_package(package_name: str):
    pm = android.context(False).getPackageManager()
    return pm.getLaunchIntentForPackage(str(package_name))


def start(value) -> bool:
    return android.start_activity(value)


def open_uri(uri: str) -> bool:
    return start(view(uri))


def share_text(text: str, title: str = "Share") -> bool:
    return start(send_text(text, title))


def open_app(package_name: str) -> bool:
    value = launch_package(package_name)
    if value is None:
        return False
    return start(value)
