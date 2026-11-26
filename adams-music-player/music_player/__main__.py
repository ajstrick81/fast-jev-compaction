"""``python -m music_player [--host HOST] [--port PORT]``"""

import argparse
import os

import uvicorn


def main() -> None:
    parser = argparse.ArgumentParser(description="Run Adam's Music Player")
    parser.add_argument("--host", default=os.environ.get("HOST", "127.0.0.1"))
    parser.add_argument("--port", type=int, default=int(os.environ.get("PORT", "8000")))
    args = parser.parse_args()

    try:  # Optional: load SPOTIFY_COOKIE from a local .env file
        from dotenv import load_dotenv

        load_dotenv()
    except ImportError:
        pass

    from .app import create_app

    print(f"Adam's Music Player → http://{args.host}:{args.port}")
    uvicorn.run(create_app(), host=args.host, port=args.port, log_level="info")


if __name__ == "__main__":
    main()
