#!/usr/bin/env python3
"""Local disposable emulator fixture for foreground-generation lifecycle.
No external API calls, no production key, no content logging. To trust the local CA,
install it only in a disposable rooted emulator's system trust store (not in the app).
"""
import argparse
import json
import ssl
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

MODEL = 'lumen-background-fixture'
KEY = 'fixture-only-not-live'

class Handler(BaseHTTPRequestHandler):
    protocol_version = 'HTTP/1.1'
    def log_message(self, fmt, *args):
        pass

    def reply(self, status, value):
        body = json.dumps(value, ensure_ascii=False).encode('utf-8')
        self.send_response(status)
        self.send_header('Content-Type','application/json; charset=utf-8')
        self.send_header('Content-Length',str(len(body)))
        self.send_header('Connection','close')
        self.end_headers(); self.wfile.write(body)
        self.close_connection = True

    def authorized(self):
        return self.headers.get('Authorization') == 'Bearer ' + KEY

    def do_GET(self):
        if not self.authorized():
            return self.reply(401, {'error':{'message':'fixture key required'}})
        if self.path != '/v1/models':
            return self.reply(404, {})
        print('GET models', flush=True)
        self.reply(200, {'data':[{'id':MODEL,'supports_images':False,'context_window':4096}]})

    def do_POST(self):
        if not self.authorized():
            return self.reply(401, {})
        if self.path != '/v1/chat/completions':
            return self.reply(404, {})
        try:
            length=int(self.headers.get('Content-Length','0'))
            if not 0 < length <= 1000000:
                raise ValueError('bad length')
            data=json.loads(self.rfile.read(length))
            if data.get('model')!=MODEL or data.get('stream') is not True:
                raise ValueError('bad fixture params')
        except Exception:
            return self.reply(400,{'error':{'message':'invalid fixture request'}})
        print('POST stream opened',flush=True)
        self.send_response(200)
        self.send_header('Content-Type','text/event-stream; charset=utf-8')
        self.send_header('Cache-Control','no-cache')
        self.send_header('Transfer-Encoding','chunked')
        self.send_header('Connection','close')
        self.end_headers()
        self.close_connection=True
        def chunked(data):
            self.wfile.write(f'{len(data):x}\r\n'.encode('ascii')+data+b'\r\n')
            self.wfile.flush()
        try:
            # Slow enough that the Activity can be destroyed/backgrounded mid-stream.
            for i,chunk in enumerate(['Проверка ', 'фоновой ', 'генерации: ', 'ответ сохранён.']):
                event={'choices':[{'delta':{'content':chunk}}]}
                if i==3:
                    event['choices'][0]['finish_reason']='stop'
                    event['usage']={'prompt_tokens':11,'completion_tokens':9}
                chunked(('data: '+json.dumps(event,ensure_ascii=False)+'\n\n').encode('utf-8'))
                print(f'fixture chunk {i+1}/4',flush=True)
                if i!=3:
                    time.sleep(self.server.delay)
            chunked(b'data: [DONE]\n\n')
            self.wfile.write(b'0\r\n\r\n');self.wfile.flush()
            print('POST stream finished',flush=True)
        except (BrokenPipeError,ConnectionResetError,ssl.SSLError):
            print('POST stream cancelled/disconnected',flush=True)


def main():
    parser=argparse.ArgumentParser()
    parser.add_argument('--cert', required=True)
    parser.add_argument('--key', required=True)
    parser.add_argument('--port', type=int, default=18443)
    parser.add_argument('--delay', type=float, default=5.0)
    args=parser.parse_args()
    server=ThreadingHTTPServer(('127.0.0.1',args.port),Handler)
    server.delay=args.delay
    context=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.minimum_version=ssl.TLSVersion.TLSv1_2
    context.load_cert_chain(args.cert,args.key)
    server.socket=context.wrap_socket(server.socket,server_side=True)
    print(f'Fixture: https://127.0.0.1:{server.server_port}/v1',flush=True)
    server.serve_forever()

if __name__=='__main__':
    main()
