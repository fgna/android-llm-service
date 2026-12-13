import json
import subprocess
import unittest
from unittest.mock import Mock
from bridge import validate, parse_output, generate

MODEL = "local/qwen"
def event(text):
    return json.dumps({"type":"text","part":{"type":"text","text":text}})

class BridgeTest(unittest.TestCase):
    def test_request(self):
        self.assertEqual(validate({"model":MODEL,"stream":False,"messages":[{"role":"user","content":"hello"}]}, MODEL), "hello")
    def test_invalid_requests(self):
        for data in ({}, {"model":"external/model"}, {"model":MODEL,"stream":True}, {"model":MODEL,"tools":[]}):
            with self.assertRaises(ValueError):
                validate(data, MODEL)
    def test_output(self):
        self.assertEqual(parse_output(event("hello")+ "\n"+event(" world")), "hello world")
        for output in ("", '{"type":"error"}', '{"type":"tool_use"}'):
            with self.assertRaises(RuntimeError):
                parse_output(output)
    def test_command(self):
        runner = Mock(return_value=subprocess.CompletedProcess([],0,event("ok"),""))
        prompt = "--auto; $(touch bad)"
        self.assertEqual(generate(prompt, MODEL, "/tmp", 12, runner), "ok")
        args, kwargs = runner.call_args
        self.assertEqual(args[0][-2:], ["--",prompt])
        self.assertEqual(args[0][3], MODEL)
        self.assertEqual(kwargs["stdin"], subprocess.DEVNULL)
        self.assertEqual(kwargs["timeout"],12)
        self.assertTrue(kwargs["check"])
        self.assertFalse(kwargs.get("shell",False))
    def test_timeout(self):
        runner = Mock(side_effect=subprocess.TimeoutExpired("opencode",1))
        with self.assertRaises(subprocess.TimeoutExpired):
            generate("hello", MODEL, "/tmp", 1, runner)
if __name__ == "__main__":
    unittest.main()
