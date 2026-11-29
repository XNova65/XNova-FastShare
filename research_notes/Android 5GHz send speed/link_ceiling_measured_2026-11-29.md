# What the Redmi 9 Power <-> Galaxy M35 direct link can carry (measured 2026-11-29)

**Question (owner):** can phone-to-phone on 5 GHz reach at least 50 MB/s?

## Method
- Link: FastShare's Wi-Fi Direct group on 5745 MHz (same channel as the router; both phones' router links 390-433 Mbps).
- A 2.5 GB Redmi -> M35 FastShare send brought the link up; after 12 s, a plain Java UDP flood (1472-byte payloads, no
  app, TLS or ACKs; run with `app_process`) filled it for 14 s in each direction. Delivered bytes were read from each
  phone's own p2p interface counter and clock, so everything arriving is counted, FastShare's traffic included.

## Results (MB/s, 1 MB = 10^6 bytes)
| | run 1 | run 2 |
|---|---|---|
| FastShare alone (interface bytes, headers included) | 31.6 | 36.6 |
| UDP Redmi -> M35: payload delivered | 35.0 | 40.1 |
| UDP Redmi -> M35: everything arriving | 35.4 | 42.1 |
| UDP M35 -> Redmi: payload / both directions together (FastShare also sending the other way) | 26.8 / 26.4 | 31.8 / 35.6 |

Highest of any measurement on 2026-11-29: 42.1 MB/s (this test). Other tests peaked at 39.3 (FastShare + extra streams).
UDP M35 -> Redmi is not a clean figure: FastShare's own transfer ran the other way at the same time.

## Conclusion
- Both phones report a 433 Mbps maximum on their **router** link (54 MB/s of raw radio signal); the direct link's own
  rate was never read. The conclusion rests on the measurement: the best delivered traffic on the direct link was
  42.1 MB/s (78 % of 433 Mbps).
- In the same runs FastShare carried 89 % and 87 % of what the raw test carried (31.6 vs 35.4, 36.6 vs 42.1, both
  counted at the interface).
- So **50 MB/s is not reachable on this pair** with any app or protocol: even unacknowledged raw data did not reach it.
- FastShare's file speed in clean 5 GHz sends was about 31-33 MB/s (best whole file 37.5). Raw UDP in the same run as a
  36.6 MB/s FastShare window was 42.1, so a custom reliable-UDP protocol could at most gain on the order of 10-15 %;
  it would still not reach 50 and is a large change. Not recommended.
- For >= 50 MB/s both phones need a faster radio than the Redmi's (e.g. two spatial streams = 867 Mbps on 80 MHz Wi-Fi 5,
  or Wi-Fi 6). Untested with FastShare. The app's own pipeline measured far above that on these phones (sender read about
  500 MB/s, SHA-256 about 700 MB/s; Redmi receive write+hash about 250 MB/s).

## Outside sources (read 2026-11-29; none measured this pair)
- Single-stream 802.11ac phone test: about 238 Mbps TCP at close range on a 433 Mbps link
  ([Network World](https://www.networkworld.com/article/680780/wireless-802-11ac-gigabit-wi-fi-starts-to-show-potential-limits.html)).
- Galaxy S20 / Note 20: 1.1 GB in about 26 s over Wi-Fi Direct, about 40 MB/s
  ([PhoneArena](https://www.phonearena.com/news/samsung-galaxy-s20-note-20-ultra-quick-share-large-file-video-transfer_id122661)).
- One informal user test, Galaxy S6 -> Note 9: about 54.7 MB/s Wi-Fi Direct, about 33 MB/s Quick Share
  ([post](https://scribe.disroot.org/post/633392)).
- Redmi 9 Power: 802.11 a/b/g/n/ac dual band ([Xiaomi](https://www.mi.com/in/redmi-9-power/specs/)); no source found for its
  stream count; the 433 Mbps figure is what the phone itself reports.
