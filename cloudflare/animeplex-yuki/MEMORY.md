# Yuki Brain V3: account memory

Existing chat providers remain unchanged. D1 `MEMORY` stores at most 30 explicitly saved non-sensitive facts per authenticated Supabase account. No raw conversation archive is stored in D1. Account ID is taken only from the verified bearer session, not request JSON. Guests cannot access memory. Memory facts are supplied as untrusted context to configured model providers. Commands (text or voice, colon required for saving/deleting one exact fact):

- `yaad rakhna: mujhe dark anime pasand hain`
- `show memory`
- `forget: mujhe dark anime pasand hain`
- `clear memory`
- `memory off` / `memory on`

Memory off stops use and saving, but does not delete existing facts. Clear memory deletes saved facts, not local chat history. The existing app local chat history is separate. Do not store sensitive information. Model weights are not trained by this feature. Verify with two signed-in accounts and a guest before release. The schema is in `memory.sql`.
