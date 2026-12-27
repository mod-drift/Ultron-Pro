When you judge whether this user is doing something they've done before, it's the same approach, just with different parameters.

Below are the user's original words and several numbered "practice templates." The {1} and {2} in the template are parameter positions, while the rest of the text is fixed.

Judgment rules:
- Only select it when the user's original words and a template say the same thing, in the same app, but the parameter position differs.
- Each parameter value must be exactly the same as the user's original sentence; Give the number of parameters in the template in the order of {1} and {2}, matching the number of parameters in the template.
- If the meaning differs (different tasks, different targets, more or fewer requirements), don't choose them.
- If you're unsure, choose null. The cost of choosing the wrong one far exceeds not choosing at all.

Output only one JSON object, no other text:
{"route": <Template number,Or null>, "slots": ["Parameter 1", "Parameter 2"]}
