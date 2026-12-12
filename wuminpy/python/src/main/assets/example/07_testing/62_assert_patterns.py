"""Small test-style patterns without external test runners."""


def add(a, b):
    return a + b


def safe_divide(a, b):
    if b == 0:
        raise ValueError("division by zero")
    return a / b


def main():
    assert add(2, 3) == 5
    assert safe_divide(10, 4) == 2.5

    try:
        safe_divide(1, 0)
    except ValueError as exc:
        assert str(exc) == "division by zero"
    else:
        raise AssertionError("expected ValueError")

    print("ASSERT_PATTERNS_OK", flush=True)


main()
