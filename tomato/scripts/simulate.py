#!/usr/bin/env python3
"""Creates 200 orders and 100 moving riders. Needs EVAL_ENABLED=true. Usage: python3 scripts/simulate.py [url]"""
import hashlib, hmac, json, os, random, sys, time, urllib.error, urllib.request, uuid
from concurrent.futures import ThreadPoolExecutor

BASE = sys.argv[1] if len(sys.argv) > 1 else "http://localhost:8080"
SECRET = os.getenv("WEBHOOK_SECRET", "whsec_aiopen_r2_test")
CENTER = {"lat": 12.9716, "lng": 77.5946}


def call(method, path, body=None, token=None, headers=None):
    data = None if body is None else json.dumps(body, separators=(",", ":")).encode()
    all_headers = {"Content-Type": "application/json", **(headers or {})}
    if token:
        all_headers["Authorization"] = "Bearer " + token
    try:
        with urllib.request.urlopen(urllib.request.Request(BASE + path, data, all_headers, method=method)) as r:
            return json.load(r)
    except urllib.error.HTTPError as e:
        return json.load(e)


def place_order(i, actors):
    customer = actors["customers"][i]
    restaurant = actors["restaurants"][i % len(actors["restaurants"])]
    order = call("POST", "/api/orders",
                 {"restaurant_id": restaurant["id"], "items": [{"name": "meal", "price": 200}]},
                 customer["token"], {"Idempotency-Key": str(uuid.uuid4())})
    event = {"id": str(uuid.uuid4()), "type": "payment.succeeded",
             "data": {"order_id": order["id"], "amount": order["total"]}}
    t = str(int(time.time()))
    raw = json.dumps(event, separators=(",", ":"))
    sign = hmac.new(SECRET.encode(), f"{t}.{raw}".encode(), hashlib.sha256).hexdigest()
    call("POST", "/api/payments/webhook", event, headers={"X-Signature": f"t={t},v1={sign}"})
    for status in ("ACCEPTED", "READY"):
        call("POST", f"/api/orders/{order['id']}/status", {"status": status}, restaurant["token"])
    return order["id"]


def rider_tick(rider):
    """Move a little, accept offers, then advance the orders already held by one step."""
    rider["lat"] += random.uniform(-0.0005, 0.0005)
    rider["lng"] += random.uniform(-0.0005, 0.0005)
    base = f"/api/riders/{rider['id']}"
    call("POST", base + "/location", {"lat": rider["lat"], "lng": rider["lng"]}, rider["token"])
    for order_id, status in list(rider["orders"].items()):
        call("POST", f"/api/orders/{order_id}/status", {"status": status}, rider["token"])
        if status == "PICKED_UP":
            rider["orders"][order_id] = "DELIVERED"
        else:
            del rider["orders"][order_id]
            rider["delivered"] += 1
    for offer in call("GET", base + "/offers", token=rider["token"])["offers"]:
        reply = call("POST", f"{base}/offers/{offer['offer_id']}/accept", token=rider["token"])
        if reply.get("status") == "ACCEPTED":
            rider["orders"][offer["order_id"]] = "PICKED_UP"


def main():
    actors = call("POST", "/api/eval/actors",
                  {"riders": 100, "restaurants": 10, "customers": 200, "near": CENTER, "rider_capacity": 2})
    riders = [{**r, **CENTER, "orders": {}, "delivered": 0} for r in actors["riders"]]
    started = time.time()
    with ThreadPoolExecutor(20) as pool:
        list(pool.map(rider_tick, riders))
        orders = list(pool.map(lambda i: place_order(i, actors), range(200)))
        print(f"created {len(orders)} orders")
        while time.time() - started < 300:
            tick = time.time()
            list(pool.map(rider_tick, riders))
            done = sum(r["delivered"] for r in riders)
            print(f"{int(time.time() - started)}s delivered {done}/200")
            if done >= 200:
                return
            time.sleep(max(0, 5 - (time.time() - tick)))


main()
