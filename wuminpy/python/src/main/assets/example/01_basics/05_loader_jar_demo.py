"""Load the bundled testlib.jar and call Java methods."""

import os

from wumin.util import loader


def main():
    loader.set_script_dir(__file__)
    jar_path = os.path.join(os.path.dirname(__file__), "testlib.jar")

    print("jar exists:", os.path.exists(jar_path), jar_path, flush=True)
    classes = loader.list_classes(jar_path)
    print("classes:", classes, flush=True)

    Hello = loader.load_class(jar_path, "com.example.test.Hello")
    print("static greet:", Hello.greet(), flush=True)
    print("static package:", Hello.getPackage(), flush=True)

    obj = Hello("WuminPy", 2)
    print("name:", obj.getName(), flush=True)
    print("version:", obj.getVersion(), flush=True)
    print("sayHi:", obj.sayHi("Python"), flush=True)
    print("add:", obj.add(7, 35), flush=True)

    loader.unload(jar_path)
    print("LOADER_JAR_DEMO_OK", flush=True)


main()
