# 3. Creating scenarios

[日本語](03-scenarios.md) | **English**

[← Registering domains](02-domains.en.md) | [Contents](README.en.md) | [Preview →](04-preview.en.md)

A scenario is the sequence of operations one virtual user performs. There are four ways to create one.

| Way | When |
|---|---|
| Record by operating the screen | The normal way. No scripting |
| Import a HAR | You have traffic recorded on your own machine |
| Create from a template | You want to try right away (the droneshop example, or an exported file) |
| Register from an exported file | Moving a scenario from another environment |

The list of registered scenarios is right below "Record by operating the screen".

![New scenario](images/en/scenarios.png)

## Record by operating the screen

![Starting a recording](images/en/scenarios-record.png)

1. Choose the domain.
2. Enter a scenario name and target URL, then press "Start recording".
   To type the steps instead of recording, press "Create a blank scenario" and use "Add step" on the edit screen.
3. A recording window opens. Operate it as usual.

![Recording](images/en/record.png)

4. Press "Finish and register" when done, or "Abort" to cancel.

- Operations are **really performed**. Placing an order creates an order.
- You can type directly into the screen. If Japanese input does not work, open the fallback at the top and send the text from there.
- One recording at a time, cut off after 15 minutes.
- Only registered domains can be opened.

For what cannot be recorded (WebSocket, other domains and so on), see [Creating and checking scenarios](../scenarios.en.md#what-cannot-be-recorded).

## Import a HAR

To record on your own machine, create a HAR with:

```bash
npx playwright codegen --save-har=order.har http://localhost:8088
```

Under "Import a recording", give a scenario name and the HAR file, then press "Import". Normally keep these three ticked.

| Option | Effect |
|---|---|
| Exclude images, CSS, JavaScript and fonts | The scenario does not load page assets |
| Mask passwords and credentials | Values are not kept in the scenario ([how they are detected](../scenarios.en.md#how-passwords-and-credentials-are-detected)) |
| Carry over CSRF / login tokens and hidden values automatically | Fetched again from earlier responses on each run |

## Create from a template

Choose the droneshop example, or choose a template file and give a JSON saved with "Export". Enter the target URL and
create the scenario. Running the droneshop example really creates order data.

## Merge two scenarios

With two or more scenarios, "Merge scenarios" appears. It creates a new scenario with the steps of the second after those of
the first. The two originals are kept.

## Edit a scenario

Open it with "Edit" in the list.

![Registered scenarios](images/en/scenarios-list.png)

![Editing steps](images/en/edit-steps.png)

| Field | Meaning |
|---|---|
| Name, method, path | The request to send |
| Success status | Blank uses the default |
| Text the response must contain | Fails if missing, which catches error pages returned with 200 |
| Target response time (s) | Blank uses the test-wide target |
| Think time min / max (s) | Wait before the next operation |
| Headers, request body | One "name: value" per line |
| Values to extract | One "name regex\|json\|header expression" per line. Use as `${name}` in later steps |
| Data arrival check | See [chapter 7](07-monitoring.en.md#check-data-arrival) |

The controls at the bottom apply a think time to all steps at once.

## Test data (CSV)

To send different values per virtual user, use CSV. The first line holds column names; write `${column}` in request bodies.

"Create CSV template" turns form fields into columns. For list boxes, pick the options to use.
Press "Create with selected values" to build the CSV, add rows, then save.

![CSV template](images/en/edit-csvmaker.png)

Save with one of:

- "Save"
- "Save and try with 1 user": sends one user's requests to check.
- "Save and preview": moves to the screen in the [next chapter](04-preview.en.md).

Do not write secrets in the CSV or on screen. Put them in the environment variable `GANGI_SECRET_<NAME>` and refer to them as `${secret.name}`.

---

[← Registering domains](02-domains.en.md) | [Contents](README.en.md) | [Preview →](04-preview.en.md)
