# 4. Preview

[日本語](04-preview.md) | **English**

[← Creating scenarios](03-scenarios.en.md) | [Contents](README.en.md) | [Running a test →](05-test.en.md)

Before applying load, check with one user that the scenario works. Open it with "Preview" in the list.

![Preview before running](images/en/preview.png)

Nothing has been sent yet. Open the test data to choose a CSV row.

| Button | Effect |
|---|---|
| Run this row in a browser screen | Watch a browser perform it |
| Run with this row | Send one user's requests and show the responses |
| Run all from the top | Send CSV rows one by one |

All of them **really send** to the target.

## Run with this row

Shows pass/fail, status, time, what was sent and the response page for each step.

![Result](images/en/preview-result.png)

Input fields in the response page are filled with the values sent next. Target JavaScript does not run, so screens built
with JavaScript look empty.

When a response holds a value such as an order number, use "Use as arrival check" on the step to set up both the extraction and
the URL that confirms arrival.

## Run this row in a browser screen

A browser in a separate window performs the scenario. The place being operated is marked with a red frame and circle.

Typing into a field:

![Typing](images/en/replay-input.png)

Pressing the submit button:

![Pressing the button](images/en/replay-button.png)

Opening a link:

![Opening a link](images/en/replay-link.png)

When finished, the result appears on the preview screen and the window closes after 3 seconds. It shares the browser with
recording, so they cannot be used at the same time. Allow popups if they are blocked.

## Run all from the top

Sends CSV rows from the first one (up to 100, can be stopped). Click a row to see its contents.

![Results per row](images/en/preview-all.png)

## Save the result

After a run, "Save result" saves what is shown as one HTML file. Authentication headers and `GANGI_SECRET_` values are masked,
but entered values and responses are included as they are. Check it before sharing.

---

[← Creating scenarios](03-scenarios.en.md) | [Contents](README.en.md) | [Running a test →](05-test.en.md)
