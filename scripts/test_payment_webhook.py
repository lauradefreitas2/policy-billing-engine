import hashlib
import hmac
import unittest
from urllib.error import URLError
from payment_webhook import build_request, NoRedirect


class PaymentWebhookTest(unittest.TestCase):
    secret = "test-only-webhook-secret-at-least-32-characters"

    def test_signs_exact_bytes_including_trailing_newline(self):
        body = b'{"amount":99.90}\n'
        request = build_request("https://payments.example", body, self.secret, 123)
        expected = hmac.new(self.secret.encode(), b"123." + body, hashlib.sha256).hexdigest()
        self.assertEqual(request.get_header("X-payment-signature"), "sha256=" + expected)
        self.assertEqual(request.data, body)
        self.assertEqual(request.full_url, "https://payments.example/api/v1/webhooks/payments")

    def test_refuses_plaintext_remote_or_credential_bearing_urls(self):
        for url in ["http://remote.example", "ftp://localhost", "https://user:pass@example.com",
                    "https://example.com?token=secret", "https://example.com#fragment"]:
            with self.subTest(url=url), self.assertRaises(ValueError):
                build_request(url, b"{}", self.secret)

    def test_localhost_is_allowed_and_inputs_are_validated(self):
        self.assertEqual(build_request("http://localhost:8080/", b"{}", self.secret).get_method(), "POST")
        for body, secret in [(b"{}", "short"), (b"[]", self.secret), (b"invalid", self.secret),
                             (b"x" * 65_537, self.secret)]:
            with self.subTest(body=body[:10]), self.assertRaises(ValueError):
                build_request("http://localhost:8080", body, secret)

    def test_redirect_cannot_forward_signature(self):
        with self.assertRaises(URLError):
            NoRedirect().redirect_request(None, None, 307, "redirect", {}, "https://other.example")


if __name__ == "__main__":
    unittest.main()
