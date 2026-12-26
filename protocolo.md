# Client–server protocol (draft)
 
SD project, task orchestration. To be reviewed by the group.
 
## Conventions
 
- One TCP connection per client. All numbers are written with `DataOutputStream` (big-endian).
- `str` = `int length` + that many UTF-8 bytes.
- `strlist` = `int count` + `count` × `str`.
 
## Frame
 
| Field | Type | Meaning |
|---|---|---|
| tag | int | Chosen by the client, unique per request on that connection. Replies copy it. |
| type | byte | Message type |
| length | int | Payload size in bytes |
| payload | bytes | Depends on the type |
 
## Requests (client to server)
 
| Code | Name | Payload | Success reply |
|---|---|---|---|
| 1 | REGISTER | str name, str password, str institution | OK |
| 2 | LOGIN | str name, str password | OK |
| 3 | SUBMIT | graph, strlist input | RESULT |
| 4 | STATUS | empty | STATUS_REPLY |
| 5 | ADD_AGENT | str type, str host, int port, int capacity | OK |
| 6 | REMOVE_AGENT | str host, int port | OK, once running RPCs finish |
| 7 | NEW_WINDOW | byte scope (0 user, 1 institution), str name | OK |
| 8 | SYSTEM_STATUS | empty | SYSTEM_REPLY |
 
Codes 5 to 8 are for the administrator only. The administrator uses LOGIN with an account configured on the server.
 
## Replies (server to client)
 
| Code | Name | Payload |
|---|---|---|
| 20 | OK | empty |
| 21 | ERROR | byte code, str message |
| 22 | RESULT | strlist output |
| 23 | BLOCKED | empty |
| 24 | RESUMED | empty |
| 25 | STATUS_REPLY | int used, int LC, int instUsed, int LI, int n, then n × (int submitTag, byte state, int stepsDone, int stepsTotal) |
| 26 | SYSTEM_REPLY | int n, then n × (str type, str host, int port, int capacity, int running, byte removing) |
 
Task state: 0 running, 1 blocked on tokens.
 
## Error codes
 
| Code | Meaning |
|---|---|
| 1 | Not authenticated |
| 2 | Wrong name or password |
| 3 | User already exists |
| 4 | Not allowed (admin only) |
| 5 | Invalid graph |
| 6 | Step type with no registered agent |
| 7 | Step cost exceeds a token limit |
| 8 | Agent failure |
| 9 | Unknown agent, user or institution |
 
## Graph
 
`int nodeCount`, then for each node: `str type`, `int depCount`, `depCount` × `int dependency`.
 
A node's ID is its position, starting at 0. It may only depend on lower IDs, which rules out cycles. Only node 0 has no dependencies (it receives the input), and only the last node has no successors (it produces the output).
 
## Rules
 
- Before a successful LOGIN, the server accepts only REGISTER and LOGIN. Anything else gets ERROR 1.
- A SUBMIT ends with exactly one RESULT or ERROR.
- BLOCKED is sent when a task first has a step waiting for tokens. RESUMED is sent when it has none left waiting. The pair may repeat.
- Replies can arrive in any order, so the client matches them by tag.
 
## To decide
 
- Maximum accepted payload size.
- What happens to a user's running tasks if the connection closes.
- Whether to retry a step when an agent connection fails.
 
