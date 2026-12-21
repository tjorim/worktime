# Local backup restore

The Settings backup format supports version 1 only. Unsupported versions and
invalid records are rejected before preferences or collections are replaced.
Record IDs must be nonempty and unique within their domain. Dates, time values,
optional fields and references must be valid. Errors identify the section and
one-based record position; position 0 identifies the section or format itself.

An omitted section leaves that domain untouched. An explicitly empty array (or
empty work-location object) replaces the domain with no records, including
server-only records when signed in. A preferences-only restore needs no domain
sync. Export continues omitting empty domains for compatibility; clearing a domain
requires an explicitly present empty section.

Task-to-Gantt and Gantt-to-label links survive export and restore. For partial
backups, a referenced target must exist either in the included replacement target
domain or, when that domain is omitted, in the current local collection. Missing
targets reject the entire restore rather than silently removing links. Sync the
destination first or include the target domain in the backup before trying again.
A replacement also rejects removing targets still referenced by retained local
records in omitted source domains. Older backups whose exports already lost
these fields cannot recover the links.

Task timestamps use the application's local `YYYY-MM-DDTHH:mm` format; stopped
tasks must end later on the same day. Templates require nonblank text and strict
`HH:mm` times. Present known preference fields must use their supported values
(including legacy v1 values such as `scheduleView: "today" | "week"`,
`timeTrackingView: "config"`, and object-form `ganttViewMode`, which are
normalized on restore). Legacy v1 backups whose `timeOff` section is a raw
`.hday` string are also accepted and converted into canonical time-off entries
on restore. These checks match the readers and sync filters so accepted rows are
not dropped on reload or upload.

Sync applies referring-record changes before deleting Gantt targets, then labels. Label creation
still precedes records that reference new labels. This ordering also applies to
merged outbox retries; an interrupted replacement can safely resend the full
payload without losing its deferred label deletions.
