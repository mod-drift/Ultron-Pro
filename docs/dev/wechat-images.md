# WeChat picture sending and receiving

The text, pictures and multiple images from the same message are received in the hype channel. The images are still the same as the original channel, and no new active machines are created.

##Receive

`WechatMessage.userContent()` Merge text contents and keep the original order of the photo list. Messages containing only text items that refer to a picture will be from `ref_msg.message_item` Take out the picture and import it with the question. Only this attachment is handled when the message itself is attached; only the number is quoted when the message is recently registered with the same micro-letter bound and session 512 Finds the original figure in the entry. The original message is by `message_id`(Preliminary first non-empty level when missing `msg_id`) Register, quote by `svr_id`(Performance of quoted item when missing `msg_id`) Matches. Saves the atomic path, size and size at import SHA-256;reconciling files after restarting and handing over to a task. When the original chart is missing or changed, please re-transmit.`WechatChannel` Check the personal chats currently being held and check the books before downloading; no group messages are received.`WechatApi.downloadImage()` From Wisdom CDN Download, Press iLink It's... AES-128-ECB / PKCS#7 Rules decrypted.

Host `StoredWechatImages` takes a temporary photo and calls the existing `Attachments.withTaskFiles` to import the current linework after the Android decoded border check and necessary scaling. The attachments are still in `AttachmentLines` format, so new tasks, questions, persistent queues and `read_file` are used again. When the main model does not support the picture, `read_file` is logically defined as the feedback capacity limits.

The whole picture is imported successfully, the atom is written into the micro-mail pending account book, then given to the task, and then the cursor is advanced. Replaying pending uses the original working area path without repeating the download; the message is confirmed after the job has been registered. Downloading or importing failed to write a separate failed notification, and the message does not degenerate into a missing text job. The old import during pause, switch or stop returns to the scrolling file.

ULTRON-PRO Local resource limits: highest per message 10 One picture, each with the most downloads 10 MiB(Annex size caps pressed more hours. See the rule. `ChannelImagePolicy`, four channels are shared; this is the client limit, not the limit of the micro-credit service. Android Decoding. Original pixels are the most. 64 MiPixels, the decoded image is sampled; the largest number of images given to the task 5 MiBThe longest side 4096 Pixels. Normal. PNG/JPEG/WebP (a) To retain the original bytes where no adjustment is required;GIF Import as static pictures. Micro-Media quotes and keys do not write job tips.CDN Request not taken. Bot Right of conscience.

## Reply

The user requests to return the screenshots to be saved as PNG in the workspace by `phone_screenshot` /K2KT, and then to call `share_file` to the user. The main unvisible model can also save the screenshot; screen protection and screen access door is disabled to match the original tool.

`TaskService` From this run real `SharedFile` Exports the selected picture in the record without parses any file path in the final answer.`ResultDelivery` First, you have to permanently complete the text and separate service records for each picture, and then you have to send them individually.`WechatChannel` Read-only MediaStore Export URI Or the file address in the conversation.(`attachfiles` From the provider. `/kept/` Down)Check size and existing SHA-256, and then call `getuploadurl`, upload encrypted pictures, re-check binding status, and pass `sendmessage` Send `image_item`。

Upload failed as Failed; photo messages are posted but not sure when responding to Uncertain. Only Pending items are sent and no Delivered or Uncertain items are sent over and over again when you are restored; neither image failed or unsure will record the result of the whole batch as all service. The picture itself is up to 10 MiB; valid photo format is checked for content signature.

## Verification entry

- Core: `WechatImagesTest` verifies encrypted interoperability, CDN upload and download, media request construction, authentication isolation, size limit and cancellation; `ScreenshotExportTest` verifies screenshot saving and protection.
- App JVM: `WechatImageFilesTest`, `WechatImageChannelTest` verify real file import, message replay, failure notification, binding change and image reply; `ResultDeliveryTest`, `FileOutboxStoreTest`, `RunRecoveryTest` cover independent delivery and restart recovery.
- Device: `WechatImagePreparationTest` Checks Android image decoding and sampling. This test is only compiled when there is no device, and does not represent actual running.
- WeChat joint debugging: I send a single picture, text and multiple pictures via private chat and let ULTRON-PRO read it; request a screenshot and send it back; pause/change bundles during downloading; test failure and restart recovery. Real binding and phone required, MockWebServer testing does not replace this acceptance.

The protocol is based on the LD1KL, uploading of / downloads and image message construction of the official plugin [Tencent/openclaw-weixin](https://github.com/Tencent/openclaw-weixin/tree/0ad1ae91347a938f52f1e4e2abd6dcda51e05f9e). ULTRON-PRO uses its own Kotlin client interface, without new OpenClaw being used to run.
