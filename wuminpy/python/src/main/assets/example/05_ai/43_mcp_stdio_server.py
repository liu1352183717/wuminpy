#!/usr/bin/env python3
"""
Simple MCP (Model Context Protocol) Test Server
Uses JSON-RPC over stdio with a single echo tool.
"""

import sys
import json
import threading

def log(msg):
    """Log to stderr (stdout is used for MCP protocol)"""
    print(f"[MCP-TEST] {msg}", file=sys.stderr, flush=True)

def send_response(response):
    """Send JSON-RPC response via stdout"""
    line = json.dumps(response)
    sys.stdout.write(line + "\n")
    sys.stdout.flush()
    log(f"Sent: {line}")

def handle_request(request):
    """Handle a single JSON-RPC request"""
    method = request.get("method", "")
    req_id = request.get("id")
    params = request.get("params", {})
    
    log(f"Received: method={method}, id={req_id}")
    
    # Handle initialize
    if method == "initialize":
        return {
            "jsonrpc": "2.0",
            "id": req_id,
            "result": {
                "protocolVersion": "2024-11-05",
                "capabilities": {
                    "tools": {}
                },
                "serverInfo": {
                    "name": "mcp-test-server",
                    "version": "1.0.0"
                }
            }
        }
    
    # Handle tools/list
    elif method == "tools/list":
        return {
            "jsonrpc": "2.0",
            "id": req_id,
            "result": {
                "tools": [
                    {
                        "name": "echo",
                        "description": "Echo back the input message",
                        "inputSchema": {
                            "type": "object",
                            "properties": {
                                "message": {
                                    "type": "string",
                                    "description": "The message to echo"
                                }
                            },
                            "required": ["message"]
                        }
                    },
                    {
                        "name": "get_time",
                        "description": "Get current server time",
                        "inputSchema": {
                            "type": "object",
                            "properties": {}
                        }
                    }
                ]
            }
        }
    
    # Handle tools/call
    elif method == "tools/call":
        tool_name = params.get("name", "")
        arguments = params.get("arguments", {})
        
        if tool_name == "echo":
            msg = arguments.get("message", "")
            result_text = f"Echo: {msg}"
        elif tool_name == "get_time":
            import datetime
            result_text = datetime.datetime.now().strftime("%Y-%m-%d %H:%M:%S")
        else:
            result_text = f"Unknown tool: {tool_name}"
        
        return {
            "jsonrpc": "2.0",
            "id": req_id,
            "result": {
                "content": [
                    {
                        "type": "text",
                        "text": result_text
                    }
                ]
            }
        }
    
    # Handle notifications (no id)
    elif method == "notifications/initialized":
        log("Client initialized notification received")
        return None  # No response for notifications
    
    else:
        return {
            "jsonrpc": "2.0",
            "id": req_id,
            "error": {
                "code": -32601,
                "message": f"Method not found: {method}"
            }
        }

def main():
    log("MCP Test Server starting...")
    log(f"Python version: {sys.version}")
    
    # Read JSON-RPC requests from stdin line by line
    for line in sys.stdin:
        line = line.strip()
        if not line:
            continue
        
        try:
            request = json.loads(line)
        except json.JSONDecodeError as e:
            log(f"JSON parse error: {e}")
            continue
        
        response = handle_request(request)
        if response is not None:
            send_response(response)

if __name__ == "__main__":
    main()
