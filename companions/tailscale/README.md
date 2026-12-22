# ultronpro-tailscale

Gives ULTRON-PRO a public HTTPS address through the user's own Tailscale account, with no server of their own.
It embeds [tsnet](https://pkg.go.dev/tailscale.com/tsnet), joins the user's tailnet, listens with Tailscale
Funnel on `:443` and forwards every request unchanged to ULTRON-PRO's loopback-only endpoint. ULTRON-PRO authenticates
every request (access token or OAuth), exactly as for requests through the self-hosted gateway
(`companions/relay`).

The Android app builds it (`:app:tailscaleBinary`, needs Go) into `lib/arm64-v8a/libultronts.so` and runs it
as a child process while remote access via Tailscale is on.

## Protocol with ULTRON-PRO

- Environment: `ULTRONPRO_TS_DIR` (node state), `ULTRONPRO_TS_UPSTREAM` (`127.0.0.1:port` of ULTRON-PRO's endpoint),
  `ULTRONPRO_TS_SECRET` (sent as `X-ULTRON-PRO-Tailscale` on every forwarded request), `ULTRONPRO_TS_HOSTNAME` (default `ultronpro`).
- stdin, one JSON object per line: `{"net":{"ifaces":[{"name":"wlan0","addrs":["192.168.1.10/24"]}],"default":"wlan0","dns":["192.168.1.1"]}}`
  (the first line must carry the network), `{"logout":true}`. Closing stdin stops the process.
- stdout, one JSON object per line: `{"state":"login","url":…}`, `{"state":"funnel","url":…,"user":…}`,
  `{"state":"ready","url":"https://….ts.net","user":…}`, `{"state":"error","message":…}`, `{"state":"loggedOut"}`.
- Forwarded requests carry `X-ULTRON-PRO-Caller`: the real client address (for Funnel, the address on the internet).
  Callers' own `X-ULTRON-PRO-Tailscale*` / `X-ULTRON-PRO-Caller` headers are dropped.

## Development

```sh
go test ./...
GOOS=android GOARCH=arm64 CGO_ENABLED=0 go build -trimpath -ldflags="-s -w" -o libultronts.so .
python3 notices.py libultronts.so   # after changing go.mod: regenerate the bundled license texts
```

The Android-specific parts (interfaces and DNS handed in by ULTRON-PRO, the certificate LocalAPI handler that
Tailscale leaves out of Android builds) follow the approach of [droidpod](https://github.com/HyunSeob/droidpod).
