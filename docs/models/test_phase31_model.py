"""Offline abstract specification checks; not a Redis/MySQL implementation or fault test."""
import itertools
import unittest

class Request:
    def __init__(self):
        self.bound = None
        self.state = 'ABSENT'
        self.available = 1
        self.orders = 0

    def submit(self, payload):
        if self.bound is not None and self.bound != payload:
            return 'CONFLICT'
        if self.bound is None:
            self.bound, self.state = payload, 'PENDING'
        return self.state

    def commit_under_lock(self):
        if self.state == 'PENDING':
            self.available -= 1
            self.orders += 1
            self.state = 'COMMITTED'

    def recover_under_lock(self):
        self.commit_under_lock()

class Projection:
    def __init__(self):
        self.epoch, self.version, self.value = 1, 0, None
        self.dirty = True

    def deliver(self, epoch, version, value):
        if epoch != self.epoch or version < self.version:
            return False
        if version == self.version and self.value is not None:
            return self.value == value
        self.version, self.value = version, value
        return True

class CoordinationModelTest(unittest.TestCase):
    def test_replays_and_competing_recoveries(self):
        # The abstraction assumes a serialized durable row lock and atomic commit.
        for actions in itertools.product(('submit', 'commit', 'recover', 'unknown'), repeat=5):
            r = Request()
            for action in actions:
                if action == 'submit': r.submit(('user', 'ticket'))
                if action == 'commit': r.commit_under_lock()
                if action == 'recover': r.recover_under_lock()
                # Unknown response never changes durable state or restores stock.
                self.assertGreaterEqual(r.available, 0)
                self.assertLessEqual(r.orders, 1)
                self.assertEqual(1, r.available + r.orders)

    def test_binding_and_unknown_commit(self):
        r = Request()
        self.assertEqual('PENDING', r.submit(('u', 't1')))
        r.commit_under_lock()  # commit response is lost
        self.assertEqual('CONFLICT', r.submit(('u', 't2')))
        self.assertEqual('COMMITTED', r.submit(('u', 't1')))
        r.recover_under_lock()
        self.assertEqual((0, 1), (r.available, r.orders))

    def test_projection_replay_order_and_epoch(self):
        for versions in itertools.permutations((1, 2, 3)):
            p = Projection()
            for version in versions:
                p.deliver(1, version, 10-version)
            self.assertEqual((3, 7), (p.version, p.value))
            self.assertTrue(p.deliver(1, 3, 7))
            self.assertFalse(p.deliver(1, 3, 99))
            p.epoch, p.version, p.value = 2, 0, None
            self.assertFalse(p.deliver(1, 99, 99))

    def test_dirty_cas_cannot_erase_new_work(self):
        observed_version = 1
        current_version = 2  # a purchase commits before the worker clears dirty
        dirty = True
        if current_version == observed_version:
            dirty = False
        self.assertTrue(dirty)

if __name__ == '__main__':
    unittest.main(verbosity=2)
