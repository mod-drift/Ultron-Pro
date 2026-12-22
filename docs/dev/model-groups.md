# model group

Model groups are an optional configuration above "use one or more specific models". A group member answers by strategy; when a call fails, the next member of the group can continue without the entire task failing.

Single model configurations remain the same. The group is only used when you want to model the main model, the visual model or the light model.

## Configuration

- Settings › Models › Advanced Settings › Model Groups: New, Edit, Delete.
- Each group has a name, policy, and member list; members can be started and stopped, and the order can be adjusted up or down.
- The group can be selected for any of the three purposes and displayed alongside the specific model on the purpose selection page.
- The main model group requires all enabled members to support tool calls; the picture viewing group requires at least one member to be able to view pictures. Lightweight groups are not mandatory, and members who do not support tools will be skipped if they require tools.

Storage still on `files/settings/providers.json`:

```json
{
  "groups": [
    {
      "id": "g-...",
      "name": "The main force takes the lead",
      "strategy": "failover",
      "sticky": true,
      "members": [
        {"config": "c-...", "priority": 0, "weight": 1},
        {"config": "c-...", "priority": 1, "weight": 1}
      ]
    }
  ],
  "uses": {
    "Main": {"use": "group", "group": "g-..."}
  }
}
```

Group members cite the configuration of id in `providers`. The configuration is therefore added to the life cycle of the "to be quoted by the group" and `ProviderStore.prune` will include group members in the "to be used".

## Strategy

- `failover` (default): In ascending order of `priority`, the next one will be used only if the previous one fails.
- `weighted`: The new conversation selects a member based on weight and then sticks to it; instead of polling for each request.
- `least-latency`: Sorted by recent success rate and latency, members with few samples are retained for exploration.
- `cost-first`: By member ' s fee slot; currently there is no interface to fill in the fee slot, first on a priority basis.

`sticky` default open: The same conversation is fixed on one member, protecting prefix caches. Only failure changes.

## Failed transfer

| Error | Retry with Members | Replacement |
| --- | --- | --- |
| Limited flow, 5xx, network, cut flow, no agency | 1 only happens when there are more than one candidate in the group | Yes |
| Accumulation, amount, model not available /, unsupported tool, login failure | Yes | Yes |
| Content clearance denied | Yes | No (no more liberal service providers) |
| The context is too long | Hand over to compression process | Yes |
| Request per se is incorrect, resolution failed, cancellation | Yes | Yes |

The time to wait for the restricted stream (`Retry-After`, without avoiding the number of consecutive streams) exceeds the time for 5 seconds: the next candidate is in the group, which varies and changes directly; the last candidate is the main model and is provided with backup, or wait for a second try. The limit cools by model name, and the two members have the same model name, and then wait until the request is completed.

The change of membership takes place before the request starts. The current is spouted and replaced, and the preview of the interface is cleared; the half-way answer is not historical. The tool that has been implemented will not be reworked because the model is changed.

## Per-member context and private data

`ModelCaller` has been able to maintain a compression state and a volume anchor by model; the group only allows it to be selected by the member at a call. When a member is selected, the compressed window, the compression trigger, the picture ceiling is used by the member itself. The main model group's capacity is to rank in the top member: the master member cannot see the chart without opening the cut-off chart, avoiding the permanent exclusion of the first one from the history; the true tape request is still addressed only to the member who can see it.

The private fields of different service providers cannot be sent to another home. `ModelCaller` notes who sent each assistant message, and removes the other `Part.Thinking` and `Part.ToolCall.opaque` when changing members. `GroupPool.complete` is removed without passing through the one-time calls (starting title, classification, verification, visuals) of `ModelCaller`, and only removes these fields when the transfer occurs.

## Health and Cooldown

`ModelHealthRegistry` Press "Supplier" + The model "recognizes continuous failure, cooling until when, and delay in the near future; shares within the process, restarting the clean-up. `Retry-After`(No rule 30 (Secs)/Line cooling 5 The rest double, top of the line. 10 Minutes. Put a request in after cooling. It'll be back.

The cooling members do not participate in the selection. All members do not have time to throw `ModelError.GroupUnavailable`, and the task ends with a model and a reason.

## Observation

- The volume book remains unchanged: each member calls under the "server x model x use"
- In the running log. `ModelReply` Increase `group`;writing one when changing membership `RunEvent.State("model_route", "Group MembersA -> MembersB Reason")`. No message is recorded.
- The group editing page displays member start, stop, and strategies; the running details display the actual answer model.

## Don’t do it

- No answer merging or voting.
- Does not perform tool schema conversion across service providers.
- No per-request polling (which breaks prefix cache); weighting is per-conversation distribution.
- No parallel racing; the `ModelGroup.raceReadOnly` field is left and will be implemented in v3.

## Test

- `core`：`ModelGroupTest`、`ModelCallerGroupTest`、`FailoverPolicyTest`、`StripForeignPrivateTest`。
- `app`: `ProviderStoreGroupTest` (store round trip, prune, ungroup, provider deletion, per-member context).
- Existing `ModelRouterTest`, `AgentLoopLightTest`, `PrefixStabilityTest` remain passed; single model behavior remains unchanged.

## Related documents

- `core/src/main/kotlin/com/wangzan101/ultronpro/core/model/ModelGroup.kt`: group, member, policy, `ModelNeed`, `MemberKey`.
- `core/src/main/kotlin/com/wangzan101/ultronpro/core/agent/ModelPool.kt`: `ModelPool`, `SingleMemberPool`, `GroupPool`, health/stickiness, `FailoverPolicy`.
- `core/src/main/kotlin/com/wangzan101/ultronpro/core/agent/ModelCaller.kt`: Routing by member, trying one by one, and preparing history when changing members.
- `app/src/main/java/com/wangzan101/ultronpro/settings/ProviderStore.kt`: group storage, `RoleChoice.Group`, `modelFor` pool creation, prune.
- `app/src/main/java/com/wangzan101/ultronpro/settings/ui/models/ModelGroupScreen.kt`: Group list and editing.

## Follow-up (v2/v3)

This is a new PR

**v2**

- Group edit pages will be filled with members' weights, so that the weights will change from the current rotation of dialogue to a true distribution of weights.
- Member-level thinking level/expense level editing entrance (the fields are already there, but there is no UI).
- Group-level limit execution: RPM, concurrency, and daily token/fee of `GroupLimits` are currently only saved and not executed.
- Increase group dimensions in volume books: The same model cannot be distinguished from within or outside the group only now recorded as " service provider x model x use " .
- Delay strategy refinement: first word delay, recent window, configurable exploration rate, half-open detection.
- Optional: Remove health/cooldown status and avoid known bad members after restarting.

**v3**

- The user manually fills the cost slot / unit price, showing cost-first; does not capture the list of service prices.
- Parallel racing / best-of: Only tool-less, read-only requests are allowed, each group is explicitly enabled, and the default is off; it must be prompted that the same content will be sent to multiple users.
- Aggregation/voting: There is no good definition when it comes to tool calls, and it is not recommended to do it; if you do it, it is only plain text without tools and is turned off by default.
- Group import/export/template: only import group structure and member names, excluding Key; display members and privacy tips before importing.
- Group-level expense budget: relies on expense data.

**Explicitly not done**: Changing models mid-stream, automatic conversion of cross-service provider tool schema, using content review rejection as a reason for failover, and doing dialogue page model switching/thinking gear/Skill/MCP mounting in the model group PR (see the subsequent PR1/PR2 design for these).

When restored, complete the real machine acceptance, review and CI upstream; v2 after #288 merges and stabilizes, and v3 opens the other design.
