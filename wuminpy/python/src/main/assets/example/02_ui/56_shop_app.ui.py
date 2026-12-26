"""56 迷你商城：多页面路由、参数、购物车。"""
from wumin.ui import App, Button, Card, Column, For, Page, Row, Scaffold, State, Text

app = App(title="56 迷你商城")
cart = State([])

PRODUCTS = [
    {"id": 1, "name": "机械键盘", "price": 299},
    {"id": 2, "name": "无线鼠标", "price": 129},
    {"id": 3, "name": "显示器", "price": 899},
    {"id": 4, "name": "耳机", "price": 199},
]


def find_product(product_id):
    for item in PRODUCTS:
        if item["id"] == product_id:
            return item
    return None


@app.route("/")
def home(params):
    def make_product_card(item):
        def open_detail():
            app.router.push("/product", {"id": item["id"]})

        return Card(
            Row(
                Column(
                    Text(item["name"], text_size="@subtitle", text_color="@on_surface"),
                    Text("¥ %d" % item["price"], text_color="@on_surface_variant"),
                    spacing="2dp", width="0dp", weight=1,
                ),
                Button("详情", on_click=open_detail),
                spacing="8dp", width="match_parent", gravity="center_vertical",
            ),
            padding="12dp", radius="12dp", background="@surface_container",
            width="match_parent",
        )

    return Page(
        Scaffold(
            title="商城",
            top_bar=None,
            content=Column(
                Row(
                    Text("商品列表", text_size="@title", text_color="@on_surface", width="0dp", weight=1),
                    Button(lambda: "购物车(%d)" % len(cart.get()),
                           on_click=lambda: app.router.push("/cart")),
                    spacing="8dp", width="match_parent", gravity="center_vertical",
                ),
                For(
                    PRODUCTS,
                    make_product_card,
                    spacing="10dp", width="match_parent",
                ),
                padding="@page_padding", spacing="10dp", width="match_parent",
            ),
        ),
        width="match_parent", height="match_parent", background="@surface",
    )


@app.route("/product")
def detail(params):
    product_id = int(params.get("id", 1))
    product = find_product(product_id) or PRODUCTS[0]

    def add_to_cart():
        cart.set(list(cart.get()) + [product["id"]])

    return Page(
        Scaffold(
            title="商品详情",
            content=Column(
                Text(product["name"], text_size="@headline", text_color="@on_surface"),
                Text("价格：¥ %d" % product["price"], text_color="@on_surface_variant"),
                Button("加入购物车", on_click=add_to_cart),
                Button("返回列表", on_click=lambda: app.router.back()),
                padding="@page_padding", spacing="12dp", width="match_parent",
            ),
        ),
        width="match_parent", height="match_parent", background="@surface",
    )


@app.route("/cart")
def cart_page(params):
    def total():
        return sum(find_product(i)["price"] for i in cart.get())

    return Page(
        Scaffold(
            title="购物车",
            content=Column(
                Text("我的购物车", text_size="@title", text_color="@on_surface"),
                For(
                    cart,
                    lambda product_id: Card(
                        Row(
                            Text(find_product(product_id)["name"], text_color="@on_surface",
                                 width="0dp", weight=1),
                            Text("¥ %d" % find_product(product_id)["price"],
                                 text_color="@on_surface_variant"),
                            spacing="8dp", width="match_parent", gravity="center_vertical",
                        ),
                        padding="12dp", radius="12dp", background="@surface_container",
                        width="match_parent",
                    ),
                    empty=Text("购物车是空的", text_color="@on_surface_variant"),
                    spacing="10dp", width="match_parent",
                ),
                Text(lambda: "合计：¥ %d" % total(), text_color="@primary", text_size="@subtitle"),
                Button("继续购物", on_click=lambda: app.router.back()),
                padding="@page_padding", spacing="12dp", width="match_parent",
            ),
        ),
        width="match_parent", height="match_parent", background="@surface",
    )


app.run()
