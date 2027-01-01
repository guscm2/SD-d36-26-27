# Client–server protocol
 
SD project, task orchestration.
 
## Conventions
 
- One TCP connection per client. All numbers are written with `DataOutputStream` (big-endian).
- `str` = a string written with `writeUTF` (at most 65 535 bytes).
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
| 9 | ADD_RELAY | str host, int port | OK |
 
Codes 5 to 9 are for the administrator only. The administrator uses LOGIN with an account configured on the server.
 
## Replies (server to client)
 
| Code | Name | Payload |
|---|---|---|
| 20 | OK | empty |
| 21 | ERROR | byte code, str message |
| 22 | RESULT | strlist output |
| 23 | BLOCKED | empty |
| 24 | RESUMED | empty |
| 25 | STATUS_REPLY | int used, int LC, int instUsed, int LI, int n, then n × (int submitTag, byte state, int stepsDone, int stepsTotal) |
| 26 | SYSTEM_REPLY | int n, then n × (str type, str host, int port, int capacity, int running, int links, byte removing), then the queues and the consumption, see below |
 
Task state: 0 running, 1 blocked on tokens.

In SYSTEM_REPLY, `links` is the number of open connections to the agent. 0 means the agent is unreachable.

After the agents, SYSTEM_REPLY has:

- `int q`, then q × (str type, int waiting): paid steps waiting for a free agent of each type.
- `int LC`, `int LI`.
- `int i`, then i × (str name, int used, int blockedSteps, int u, then u × (str name, int used, int tasks)): each institution and its users. `tasks` counts unfinished tasks on all of the user's connections.
 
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
| 10 | Too many unfinished tasks on this connection |
 
## Graph
 
`int nodeCount`, then for each node: `str type`, `int depCount`, `depCount` × `int dependency`.
 
A node's ID is its position, starting at 0. It may only depend on lower IDs, which rules out cycles. Only node 0 has no dependencies (it receives the input), and only the last node has no successors (it produces the output).
 
## Rules
 
- Before a successful LOGIN, the server accepts only REGISTER and LOGIN. Anything else gets ERROR 1.
- A SUBMIT ends with exactly one RESULT or ERROR.
- BLOCKED is sent when a task first has a step waiting for tokens. RESUMED is sent when it has none left waiting. The pair may repeat.
- Replies can arrive in any order, so the client matches them by tag.
 
 
## Decisions

- Maximum payload: 16 MiB. A frame with a negative or larger length closes the connection, since the stream can no longer be trusted. A task whose result would not fit gets ERROR 8.
- If a connection closes, its tasks are cancelled: no new steps start, and the output of running RPCs is discarded.
- If an agent connection fails, the step is retried, up to 3 attempts in total, then the task gets ERROR 8. Agents keep no state, so repeating a step is safe (at least once). Its tokens are charged only once.
- If the last agent of a type is removed, tasks that still need that type get ERROR 6.
- A user may be logged in on more than one connection. Token use is shared, but STATUS lists only the tasks submitted on that connection.
- If a client does not read its replies and more than 10 000 messages or 64 MiB pile up, the server closes its connection.
- While an agent is unreachable, the server tries to reconnect every second. Its steps go back to the queue and wait.
- The agent never answers if a string of its output exceeds 65 535 bytes. The server checks this first and answers ERROR 8.
- If the joined input of a step exceeds about 16 MiB, the task gets ERROR 8.
- A step pays its tokens when its inputs are ready, before it waits for an agent. Tokens are not returned if the task fails.
- Steps waiting for tokens are released in order of arrival. A step that still does not fit does not hold back the others.
- The administrator cannot submit tasks, since that account belongs to no institution.
- While an agent is being removed, SYSTEM_STATUS still lists it, and its address cannot be registered again until the removal completes.
- A request with an unknown type closes the connection.
- A SUBMIT whose tag belongs to a running task closes the connection, since an ERROR with that tag would look like the reply to the first task.
- ADD_AGENT and ADD_RELAY do not block other requests on the connection. Each agent thread opens its own connection, and the reply is sent once every attempt has finished: OK if all succeeded, ERROR 8 otherwise.
- When a task ends, its steps waiting for tokens are discarded.
- A connection may have at most 10 000 unfinished tasks, whose requests add up to at most 64 MiB. A SUBMIT beyond that gets ERROR 10. Otherwise tasks waiting for tokens could fill the server's memory.
- The capacity given in ADD_AGENT must not exceed the agent's own N. This is an assumption: the server does not check it. The extra connections would open, but the agent would never read from them, and their steps would wait forever. There is no timeout, since a slow step looks the same as a stuck one.

## Server–relay protocol

A relay runs on a machine that hosts agents. It uses the same frame format, with tag 0. Each connection serves one connection to one agent, one request at a time.

| Code | Name | Payload |
|---|---|---|
| 1 | OPEN | str type, int agentPort |
| 2 | CALL | int n, n × int freedRun, int run, int step, int localReaders, byte wantData, int parts, then each part |
| 10 | OK | empty (reply to OPEN) |
| 11 | OUTPUT | int size, byte hasData, then a strlist if hasData is 1 |
| 12 | MISSING | empty: a stored input is gone |
| 13 | TOO_LONG | empty: a string would exceed the agent's limit |
| 14 | TOO_LARGE | empty: the output exceeds the maximum payload |

A part is byte 0 and a strlist, or byte 1 and an int: the step whose stored output is the input.

- If localReaders is above 0, the relay keeps the output until that many steps have read it.
- freedRun lists task runs whose stored data can be deleted.
- If the agent fails, the relay closes the connection.
- If stored data is lost, the task restarts without locality. Steps already paid are not charged again.
