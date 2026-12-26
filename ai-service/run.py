"""Starts the service on this computer: python run.py, or the green arrow in the IDE."""

import uvicorn

if __name__ == "__main__":
    # 127.0.0.1 means that other devices in the network cannot use it.
    uvicorn.run("app.main:app", host="127.0.0.1", port=8000)
