# Yuki Brain V3: account memory

Existing chat providers remain unchanged. D1 `MEMORY` stores at most 30 explicitly saved non-sensitive facts per authenticated Supabase account. No raw conversation archive is stored in D1. Account ID is taken only from the verified bearer session, not request JSON. Guests cannot access memory. Memory facts are supplied as untrusted context to configured model providers. Commands (text or voice, colon required for saving/deleting one exact fact):

- `yaad rakhna: mujhe dark anime pasand hain`
- `show memory`
- `forget: mujhe dark anime pasand hain`
- `clear memory`
- `memory off` / `memory on`

Memory off stops use and saving, but does not delete existing facts. Clear memory deletes saved facts, not local chat history. The existing app local chat history is separate. Do not store sensitive information. Model weights are not trained by this feature. Verify with two signed-in accounts and a guest before release. The schema is in `memory.sql`.

## Brain V4

Automatic preference memory is opt-in (`memory auto on`, `memory auto off`). Only explicitly phrased supported anime genre, language and response-length preferences are captured; no arbitrary transcript is saved. New contradictory automatic genre preferences replace old ones. `memory off` disables automatic learning too. `clear memory` removes manual and automatic facts. Cloud memory requires APK client version 3; older clients retain ordinary chat without cloud memory. Android verifies the visible profile owner against the locally decoded session subject before sending any history and discards late responses on account switches; the backend still verifies the token with Supabase. This is not model fine-tuning.
