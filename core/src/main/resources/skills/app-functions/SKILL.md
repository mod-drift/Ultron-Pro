---
name: app-functions
display: The app comes with built-in functions
description: Starting from Android 16, some apps come with built-in functions (AppFunctions) that can be called directly, so you don't need to tap the interface if you can use them
aliases: ["AppFunctions", "app function", "Apply functions"]
terms: ["AppFunctions", "app_function", "Apply functions", "No interface clicked", "Executed in the background", "Device status"]
---
## Entrance

For Android 16 (SDK 36) and above, some apps declare functions that can be directly called (AppFunctions): the system launches the app in the background to execute without opening the interface, and the result returns directly. Before operating an app, check if it has suitable functions; If not, or if the phone is running Android 16 or lower, the interface will operate as usual.

## Steps

1. **Look up function**: Execute `cmd app_function list-app-functions --package <Package name>` with `phone_system_command`. The output includes each function's id (as in the form of `Package name#Function name`), parameters, and return value descriptions. If you don't know the package name, first search the app name to find it.
2. **Function Selection**: Only select functions clearly stated in the instructions that can complete this step. Read status and lookup classes (`get*`, `search*`, `list*`) can be used directly; Changes to data or settings are treated the same as doing on the interface: don't make changes that the user hasn't requested.
3. **Execution**: `cmd app_function execute-app-function --package <Package name> --function '<Function id>' --parameters '<JSON Parameters>'`. Parameters are written as a single line of JSON according to the instructions, enclosed in single quotes.
4. **Check the Results**: Returns structured results; When an error appears, check the error message to change the parameters and try again. If that still doesn't work, return to the interface.

## Places prone to errors

- `cmd app_function` Does not exist or the list is empty: If the phone is below Android 16, or the app does not provide functions, go directly to the interface and avoid repeated rephrasing.
- The function id must be written fully (including package name and `#`), and the parameter name and type must match the description.
- Functions run only in the background, with no visible changes on the screen; Don't repeat the process just because the interface hasn't changed.
- Users should not access apps that ULTRON-PRO accesses, nor call their functions.

## How to Calculate Completion (Verify Evidence)

If the function returns successfully, the returned content (or calling the read state function again) proves that this step was completed; Open the app again when needed.

## When to stop and hand over to users

When the function requires parameters known only to the user (account, amount, recipient is more than one possibility), or when it requires payment or deletion, it first asks the user.
