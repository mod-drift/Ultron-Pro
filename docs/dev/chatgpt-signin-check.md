# Desktop check "Book in ChatGPT"

Before you get on the phone, you can walk through the other side of the OpenAI on the computer (macOS). This check is made by the same code: the model list is `core/src/main/kotlin/com/wangzan101/ultronpro/core/model/chatgpt/`, the `ModelCatalog` is called `ResponsesModel`; the entry point is `core/src/chatgptCheck/`, not App.

## Command

In the warehouse root directory:

```
./gradlew :core:chatgptSignInCheck
```

Optional parameters:

- `-Ptimeout=<sec>`:How long will the browser be back?,Default 300(5 min)。
- `-Pmodel=<slug>`: Specify which model to use; if not written, select the first inference model from the list (if not, select the first one).
- `-Pkeep`: Save the login at the end (see “Presentity” below).

## What happens

1. The `~/.ultronpro-dev/chatgpt-check/` catalogue (authorities 0700), the machine identification and registered client_id in it; repeats the same registration, as App. The first run will register a new client.
2. Play back-telephones on 127.0.0.1, print authorized addresses and open them with the default browser (script your own address if you cannot open).
3. Log in the ChatGPT account in the browser and agree to authorize. The terminal appears in order of callback, change of token, check for ID tokens, grant of `chatgpt.tokens.use.direct`, and grant of privileges, mailboxes, and validity of tokens.
4. Lists the models (slug and display names).
5. "A model to send out once."Reply with the single word: pong」,Prints the answer and the amount.
6. Tool calls round: Model calls `get_time`, returns the result as function_call_output, printing the final answer; and indicates whether there is a encrypted thought to go back to (store:false).
7. Reveal the token for a new one.
8. Finally, a summary: each step of a tack or a tack, there is a twirl when the process is not zero (Gradle shows BUILD FAILED, just look at the knot above).

Common errors are used to speak adult language, such as: `subscription_sharing_user_not_eligible` (account set, area not allowed for other App usage), `usage_limit_exceeded` (scale to ceiling), `unsupported_capability` (writes which of the requests is written), `access_denied` (authorization page point cancelled), client_id inconsistent (eliminate clientId from host.json).

To see if the start is normal, you can exit the `-Ptimeout=5` after the second when you print the authorized address and turn on the browser.

## Privacy

- Access tokens, refresh tokens, authorization codes, and ID tokens will not be printed. There is no ID token in the authorized address.
- The default token is only in the memory of this run and will be lost when the process exits.
- Add `-Pkeep` to write to `~/.ultronpro-dev/chatgpt-check/session.json` (permission 0600); only use the email in it as the login prompt next time you run it. Delete this file if it is no longer needed.
- These files are in the home directory, not in the warehouse.
