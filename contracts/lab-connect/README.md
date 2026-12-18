# Lab Connect protocol

The messages between a Lab Connect agent and the cloud (implementation guide §11.3, ADR-042), one
JSON Schema for each, in a folder for each protocol version. Every message is an envelope
(`envelope.schema.json`) whose `type` names the schema its `payload` follows. Enrolment is one
HTTP request, `POST /connect/v1/enrolments`, before the channel exists.

`libs/connect-protocol` holds the same messages as Kotlin types, which the server and the agent
share; its tests check every message against these schemas. A change to a message is a new protocol
version, and the server keeps speaking the previous one (plan §12.2 rule 6). A new type of message
changes none, so it joins the current version: a device that doesn't know it refuses it with an
acknowledgement, as `print.document` is refused by agents from before ADR-082.
