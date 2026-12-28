# SPDX-License-Identifier: Apache-2.0
"""Offline registration checks for scripts/realm.py."""
import argparse
from io import BytesIO
import json
import os
import unittest
from unittest.mock import patch
import uuid

import realm


class Registration(unittest.TestCase):
    def setUp(self):
        self.args = argparse.Namespace(key="TEAM_A", host="a.catalog.test", store=uuid.uuid4(),
                                       control="http://127.0.0.1:8080", ca=None, activate=True)
        self.entry = dict(storeId=str(self.args.store), realmKey=self.args.key, gatewayHost=self.args.host)
        self.requests = []

    def invoke(self, *states):
        answers = iter(states)

        def response(req, timeout):
            self.requests.append(req)
            state, revision = next(answers)
            return BytesIO(json.dumps(dict(self.entry, state=state, revision=revision)).encode())

        with patch.dict(os.environ, REALM_OPERATOR_TOKEN="test"), patch("urllib.request.build_opener") as client:
            client.return_value.open.side_effect = response
            return realm.register(self.args)

    def test_retry_uses_receipt_but_reads_latest(self):
        new, active = ("PROVISIONING", 1), ("ACTIVE", 2)
        self.assertEqual(self.invoke(new, new, active, active), self.invoke(new, active))
        self.assertEqual([r.method for r in self.requests], ["PUT", "GET", "PATCH", "GET", "PUT", "GET"])
        first, _, activation, _, replay, _ = self.requests
        self.assertEqual(first.get_header("Idempotency-key"), replay.get_header("Idempotency-key"))
        self.assertNotEqual(first.get_header("Idempotency-key"), activation.get_header("Idempotency-key"))
        self.assertEqual(json.loads(activation.data), {"expectedRevision": 1, "state": "ACTIVE"})

    def test_never_resume(self):
        for state in ("PAUSED", "ARCHIVED"):
            with self.assertRaises(ValueError):
                self.invoke(("PROVISIONING", 1), (state, 3))
        self.assertNotIn("PATCH", [r.method for r in self.requests])

    def test_mismatched_store(self):
        self.entry["storeId"] = str(uuid.uuid4())
        with self.assertRaises(ValueError):
            self.invoke(("PROVISIONING", 1))
        self.assertEqual(len(self.requests), 1)

    def test_invalid_input(self):
        for field, value in [("key", "DEFAULT"), ("key", "a"), ("host", "a.example:443"),
                             ("control", "http://ops.internal"), ("control", "https://user@test.invalid")]:
            with patch.object(self.args, field, value), self.assertRaises(ValueError):
                self.invoke()
        self.assertFalse(self.requests)


if __name__ == "__main__":
    unittest.main()
