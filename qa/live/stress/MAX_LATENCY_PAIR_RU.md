# DeepSeek Max — одинаковый запрос через Spark и напрямую

25/26 декабря. Один последовательный парный живой тест, один endpoint Lachuga, deepseek-v4.1-flash-1214, `reasoning_effort=max`, synthetic short prompt, identical body bytes incl system/messages/model/temp/stream/max. Никаких ключей/сырого reasoning в логах. Первый A=Spark actual GenerationRunner+OpenAiTransport with forwarding HttpURLConnection, второй B=direct collector replay exactly same serialized byte array. HTTP 200 и `[DONE]` на обоих, no truncation. Wire: 1944 bytes SHA256 b086f6b75f4c12cd9cff85d59094570779ce2d97e04c9651fbebd13ebe87bde0. Не доказательство Model provider effective Max; actual sent field verified.

| Stage milliseconds | Spark | Direct |
|---|---:|---:|
| Total | 5641.662 | 2623.608 |
| Before transport (wall) | 471.898 | 0.010 |
| Serialize/open | 32.062 | 0.038 |
| Open connection → output ready | 3012.915 | 1152.346 |
| Write + close | 2.015 | 0.452 |
| Wait headers after write | 1594.700 | 1055.953 |
| Headers→first raw | 4.642 | 2.118 |
| First raw from start | 5118.232 | 2210.917 |
| First visible callback from start | 5358.667 | 2364.616 |
| Last raw / DONE | 5617.935 | 2620.418 |
| Transport end | 5623.511 | 2623.575 |
| Post transport wall | 18.150 | 0.033 |
| Provider input tokens | 427 | 427 |
| Provider output tokens | 101 | 79 |
| Provider cache tokens | 0 | 256 |

Spark local preparation + serialization + post = 522.110 ms (about 9.3% of single 5.64s response). The separate open/connect and waiting for headers were much larger. The direct second experiment reused a warm context/cache and different generated content; first network/TLS setup was slower in A. No inference that total 3.018 sec difference is all Spark overhead. Measured local timing wall, not CPU; visible callback is not actual Android UI. First raw complete SSE classification in initial harness line-based, both `[DONE]` observed. Direct model-conflict flag initial implementation compared requested alias with reported alias and was a false-positive for stable provider alias; no claim identity conflict based on it. No second paid run. Refined QA source after this live pair adds metrics and strict direct termination, not a second actual live trial.

Large FieldLab stress: PDF model 65.729/66.670 s (98.59% in actual transport, includes serialization/network/parse, not pure server-side decode). Deck 123.312/124.078 s (99.38%). Code `files_list` round 105.565 s for 43 visible chars and 32641 provider-reported output tokens (may include hidden reasoning); HTML write round 180.967 s, CSS write 104.292 s. This supports conclusion large-task time dominated by API/gateway/model, but shell influences multiplicative number of separate model rounds and repeated contexts. In Work 2 of 6 requested rounds were list/read and unnecessary if actual workspace/file receipt is already sufficient, an optimization opportunity. Any adaptive reasoning reduction must be separately explicit, never automatically downshift a fixed Max. Candidate production code unchanged by this diagnostic. No APK.
