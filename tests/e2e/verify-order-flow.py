"""Verify the local Compose lifecycle through its frontend proxy."""
import argparse
import json
import uuid
from pathlib import Path
from urllib.request import Request, urlopen


def request(base, path, *, body=None, token=None, request_id=None, post=False):
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    if request_id:
        headers["X-Request-Id"] = request_id
    if post:
        headers["Origin"] = base
        payload = json.dumps(body).encode() if body is not None else b""
    else:
        payload = None
    req = Request(base + path, headers=headers, data=payload)
    with urlopen(req, timeout=20) as response:
        return response.read()


def api(base, path, **kwargs):
    result = json.loads(request(base, "/api" + path, **kwargs))
    if result["code"] != "OK":
        raise RuntimeError(f"{path} returned {result['code']}")
    return result.get("data")


def login(base, user_id):
    return api(base, "/auth/login", post=True, body={"userId": user_id})["token"]


def wallet(base, token):
    return int(api(base, "/wallet", token=token)["availableCents"])


def saved_state(base, errand_id, publisher, runner):
    return {
        "errandId": errand_id,
        "status": api(base, f"/errands/{errand_id}", token=publisher)["status"],
        "publisherBalance": wallet(base, publisher),
        "runnerBalance": wallet(base, runner),
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base", default="http://127.0.0.1:5173")
    parser.add_argument("--state-file", required=True, type=Path)
    parser.add_argument("--check-after-restart", action="store_true")
    args = parser.parse_args()
    base = args.base.rstrip("/")

    assert b'<div id="root">' in request(base, "/")
    assert json.loads(request(base, "/actuator/health/readiness"))["status"] == "UP"
    publisher = login(base, 1001)
    runner = login(base, 2001)

    if args.check_after_restart:
        expected = json.loads(args.state_file.read_text(encoding="utf-8"))
        actual = saved_state(base, expected["errandId"], publisher, runner)
        assert actual == expected, (expected, actual)
        print("PASS: task and both wallet balances survived restart")
        return

    publisher_before = wallet(base, publisher)
    runner_before = wallet(base, runner)
    reward = 1200
    published = api(base, "/errands", token=publisher, post=True, request_id=str(uuid.uuid4()), body={
        "title": "Compose demo smoke",
        "rewardCents": reward,
        "slotTotal": 1,
        "type": "DELIVERY",
    })
    errand_id = published["errandId"]
    path = f"/errands/{errand_id}"
    detail = api(base, path, token=runner)
    grabbed = api(base, path + "/grab", token=runner, post=True,
                  body={"expectedRound": detail["round"]}, request_id=str(uuid.uuid4()))
    assert grabbed["grabbed"] is True and grabbed["status"] == "SUCCEEDED"
    api(base, path + "/confirm", token=runner, post=True,
        body={"expectedRound": grabbed["appliedRound"]})
    api(base, path + "/pickup", token=runner, post=True)
    api(base, path + "/deliver", token=runner, post=True)
    assert api(base, path + "/settle", token=publisher, post=True)["result"] == "SETTLED"
    state = saved_state(base, errand_id, publisher, runner)
    assert state == {
        "errandId": errand_id,
        "status": "SETTLED",
        "publisherBalance": publisher_before - reward,
        "runnerBalance": runner_before + 1140,
    }, state
    args.state_file.write_text(json.dumps(state, indent=2) + "\n", encoding="utf-8")
    print("PASS: publish, grab, confirm, pickup, deliver, settle and wallet checks")


if __name__ == "__main__":
    main()
