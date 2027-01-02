"""Local, fictional payroll and debt data. No real identifiers or upstream calls."""
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import os


class Provider(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def respond(self, media, payload):
        data = payload.encode()
        self.send_response(200)
        self.send_header("Content-Type", media)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        if self.path not in ("/income/DEMO-0001", "/income/DEMO-0002"):
            return self.send_error(404)
        self.respond("application/json", json.dumps({
            "reference": self.path.split("/")[-1],
            "monthlyPay": "5000.00",
            "employmentCode": "EMP"
        }))

    def do_POST(self):
        if self.path != "/debt" or self.headers.get("SOAPAction") != '"urn:creditflow:demo/GetDebt"':
            return self.send_error(400)
        payload = self.rfile.read(min(4096, int(self.headers.get("Content-Length", 0))))
        if b"<d:Reference>DEMO-0001</d:Reference>" in payload:
            result = ("<d:GetDebtResponse><d:Reference>DEMO-0001</d:Reference>"
                      "<d:MonthlyDebt>950</d:MonthlyDebt><d:OtherPayments>100</d:OtherPayments>"
                      "</d:GetDebtResponse>")
        else:
            result = ("<s:Fault><faultcode>s:Server</faultcode>"
                      "<faultstring>Synthetic provider fault</faultstring></s:Fault>")
        self.respond("text/xml", '<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" '
                     'xmlns:d="urn:creditflow:demo"><s:Body>' + result + '</s:Body></s:Envelope>')


if __name__ == "__main__":
    ThreadingHTTPServer((os.getenv("DEMO_BIND", "127.0.0.1"), 9100), Provider).serve_forever()
