#!/usr/bin/env python3
"""Minimal ACP WebSocket fixture for Grokback UI/manual tests.

Auth: Authorization: Bearer <secret>  or  ?server-key=
Speaks initialize, session/new, session/load, session/prompt,
session/cancel, and session/request_permission.

  python3 fake-acp/server.py --bind 127.0.0.1:2419 --secret devsecret-change-me
"""

from __future__ import annotations

import argparse
import asyncio
import json
import uuid

try:
    import websockets
except ImportError as e:
    raise SystemExit("pip install websockets") from e


SECRET = "devsecret-change-me"


def unauthorized(ws_request):
    headers = {k.lower(): v for k, v in ws_request.headers.items()}
    auth = headers.get("authorization", "")
    if auth.startswith("Bearer ") and auth[7:] == SECRET:
        return False
    q = ws_request.path.split("?", 1)
    if len(q) == 2 and f"server-key={SECRET}" in q[1]:
        return False
    return True


async def handle(ws):
    if unauthorized(ws.request):
        await ws.close(4401, "unauthorized")
        return
    session_id = None
    async for raw in ws:
        msg = json.loads(raw)
        mid = msg.get("id")
        method = msg.get("method")
        params = msg.get("params") or {}
        if method == "initialize":
            await ws.send(
                json.dumps(
                    {
                        "jsonrpc": "2.0",
                        "id": mid,
                        "result": {
                            "protocolVersion": 1,
                            "agentCapabilities": {"loadSession": True},
                            "agentInfo": {"name": "fake-acp", "version": "0"},
                            "authMethods": [],
                        },
                    }
                )
            )
            await notify(
                ws,
                "bootstrap",
                {
                    "sessionUpdate": "available_commands_update",
                    "availableCommands": [
                        {"name": "compact", "description": "compress context"},
                        {"name": "model", "description": "switch model"},
                    ],
                },
            )
        elif method == "session/new":
            session_id = str(uuid.uuid4())
            await ws.send(
                json.dumps(
                    {
                        "jsonrpc": "2.0",
                        "id": mid,
                        "result": {"sessionId": session_id},
                    }
                )
            )
        elif method == "session/load":
            session_id = params.get("sessionId")
            await ws.send(
                json.dumps(
                    {
                        "jsonrpc": "2.0",
                        "id": mid,
                        "result": {},
                    }
                )
            )
        elif method == "session/cancel":
            continue
        elif method == "session/prompt":
            session_id = params.get("sessionId") or session_id
            text = ""
            for block in params.get("prompt") or []:
                if block.get("type") == "text":
                    text += block.get("text") or ""
            await notify(
                ws,
                session_id,
                {
                    "sessionUpdate": "agent_message_chunk",
                    "content": {"type": "text", "text": f"echo: {text}\n"},
                },
            )
            await notify(
                ws,
                session_id,
                {
                    "sessionUpdate": "tool_call",
                    "toolCallId": "call-1",
                    "title": "bash",
                    "status": "pending",
                    "rawInput": {"command": "ls -la"},
                },
            )
            req_id = "perm-1"
            await ws.send(
                json.dumps(
                    {
                        "jsonrpc": "2.0",
                        "id": req_id,
                        "method": "session/request_permission",
                        "params": {
                            "sessionId": session_id,
                            "options": [
                                {
                                    "optionId": "allow-once",
                                    "name": "Yes",
                                    "kind": "allow_once",
                                },
                                {
                                    "optionId": "reject-once",
                                    "name": "No",
                                    "kind": "reject_once",
                                },
                                {
                                    "optionId": "allow-always",
                                    "name": "Always this session",
                                    "kind": "allow_always",
                                },
                            ],
                            "toolCall": {
                                "toolCallId": "call-1",
                                "title": "bash",
                                "rawInput": {"command": "ls -la"},
                            },
                        },
                    }
                )
            )
            # wait briefly for permission response then finish
            await asyncio.sleep(0.2)
            await notify(
                ws,
                session_id,
                {
                    "sessionUpdate": "tool_call_update",
                    "toolCallId": "call-1",
                    "status": "completed",
                    "content": {"type": "text", "text": "total 0\n."},
                },
            )
            await ws.send(
                json.dumps(
                    {
                        "jsonrpc": "2.0",
                        "id": mid,
                        "result": {"stopReason": "end_turn"},
                    }
                )
            )
        else:
            if mid is not None:
                await ws.send(
                    json.dumps(
                        {
                            "jsonrpc": "2.0",
                            "id": mid,
                            "error": {"code": -32601, "message": f"unknown {method}"},
                        }
                    )
                )


async def notify(ws, session_id, update):
    await ws.send(
        json.dumps(
            {
                "jsonrpc": "2.0",
                "method": "session/update",
                "params": {"sessionId": session_id, "update": update},
            }
        )
    )


async def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--bind", default="127.0.0.1:2419")
    parser.add_argument("--secret", default="devsecret-change-me")
    args = parser.parse_args()
    global SECRET
    SECRET = args.secret
    host, port = args.bind.rsplit(":", 1)

    async def process(connection):
        if connection.path not in ("/ws", "/ws/"):
            await connection.close(4404, "use /ws")
            return
        await handle(connection)

    async with websockets.serve(process, host, int(port), process_request=None):
        print(f"fake-acp ws://{host}:{port}/ws  (secret not printed)")
        await asyncio.Future()


if __name__ == "__main__":
    asyncio.run(main())
