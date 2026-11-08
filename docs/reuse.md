# Cache reuse between turns

The app sends the whole conversation to `Aether.chat` on every turn. The
engine keeps the tokens its KV cache holds and reuses the prefix that
matches the rendered conversation; the stats line reports `reused N`.

## Measured on the phone

SmolLM2 135M Q4_0, chat on, context 4096, temperature 0.7/top-p 0.9:

| turn | prompt | prefill | reused | reply |
| --- | --- | --- | --- | --- |
| 1 ("Hello") | 33 | 33 | 0 | 511, cut at the limit |
| 2 ("Again") | 560 | 527 | 33 | 511, cut at the limit |
| 3 ("Stop") | 1087 | 527 | 560 | stopped early |

Qwen2.5 0.5B Q4_0 showed the same shape: a turn after a fresh load
prefilled 150 tokens with `reused 0`; the next turn prefilled 24 and
`reused 150`; editing the last user and regenerating reused 167. The reply
generated in the same turn is not reused by the following turn.

The next turn reused the previous **prompt** but not the reply it had just
generated. A turn later, the whole previous prompt including that reply was
reused. The likely cause is that the stored reply text re-tokenizes
differently at the assistant-header boundary from the tokens the sampler
produced; once the reply has been prefilled as part of a later prompt, it
is in the cache and is reused.

Consequences:

- Do not expect the reused count to jump by the reply length on the very
  next turn. It should jump by the prompt length, and the reply should be
  reused a turn later.
- The app cannot fix this by changing the message list: it already sends
  the full conversation. A fix would be an engine change (keep the
  rendered prompt tokens, or expose a token-level chat API). Raise it with
  the engine if it persists across families.

## Cases still to measure (M3)

- **Switching conversations**: the shared prefix is often only the system
  message; most of the new conversation is prefilled. Fine.
- **Stop mid-reply**: the cache holds the partial reply; the next turn
  should reuse it. Check the count on Qwen2.5 and SmolLM2.
- **Edit / delete / regenerate**: the prefix changes from the edited
  message; Qwen2.5 and SmolLM2 rerun from there; LFM3 (conv layers) and
  Gemma 4 (sliding window) restart at 0.
- **Thinking (LFM3, Gemma 4)**: with thinking hidden, the cache holds the
  reasoning tokens but the stored reply does not; the next turn differs
  and these families restart at 0. If every turn re-prefills, default
  thinking off for chat and raise it with the engine.
- **Dropping old turns for length**: dropping changes the start of the
  prompt, so the conversation is prefilled again. The planner drops down
  to ~60% of the context so it happens rarely.

## How to look

The stats line under each reply shows `reused N`; open the settings dialog
to change thinking/lookup/context. For a controlled run use temperature 0
and a fixed seed.
