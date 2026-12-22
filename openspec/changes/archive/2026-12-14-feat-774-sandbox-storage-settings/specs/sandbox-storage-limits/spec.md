## ADDED Requirements

### Requirement: The upper limit of the size of a single uploaded file can be set by the user.

Maximum volume of user import of individual files (chat attachments, device file import) to sandbox working areas SHALL Fixed slot from the user in the settings (%2)20051210242048 MiB) select, default 200 MiB(in line with established behaviour). SHALL Only limit the import of chat attachments and device files (in %2)SAF The authorized directory, mobile phone assistant) two entry points, each import SHALL Now fetch current slots;widthmail pictures and computer task belt files SHALL Keeps a fixed limit, independent of this setting. When values outside the slot appear in the storage SHALL Press Default 200 MiB Processing. Equipment remaining space safety line (LS)500 MiBSHALL Not affected by this setting, always in effect.

#### Scenario: The default is consistent with the status quo

- **WHEN** User who has never set a single file limit attaches a 300 MiB file to the chat
- **THEN** The file was refused to be imported. The failure reason and prompt were the same as before the setting item was introduced.

#### Scenario: Increase the settings to allow larger files

- **WHEN** User increased the single file limit to 1024 MiB and then attached the same 300 MiB file to the chat
- **THEN** The file was successfully imported into the workspace inbox/

#### Scenario: If an illegal value is saved, fall back to default

- **WHEN** The upper limit of a single file in storage is written as a value outside the range (such as 300)
- **THEN** Reading is processed as 200 MiB, and the settings page displays the default gear.

### Requirement: The upper limit of workspace space can be set by the user

The space cap for a single workspace (dialogue sandbox directory) SHALL is selected by the user from a fixed slot (4, 8, 16, 32 GB) in the settings. SHALL (consistent with existing behaviour) by default. Chat attachments check SHALL for residual import of device files using the current slot; micro-mail pictures and computer taskload files check the balance of SHALL to keep 4 GB fixed. When the value outside the slot appears in storage, SHALL is processed by 4K14KT.

#### Scenario: The default is consistent with the status quo

- **WHEN** The user has never set a workspace limit and a workspace already occupies more than 4 GB
- **THEN** New files will no longer be imported into the workspace, prompting that the workspace has reached the upper limit. The behavior is the same as before the setting item was introduced.

#### Scenario: Continue importing after increasing the level

- **WHEN** The workspace already occupies 4.2 GB, and the user has adjusted the upper limit to 8 GB.
- **THEN** New files can continue to be imported into the workspace until it exceeds 8 GB

#### Scenario: If an illegal value is saved, fall back to default

- **WHEN** The upper limit of the work area in storage is written as a value outside the range (such as 6)
- **THEN** Reading is processed as 4 GB, and the settings page displays the default gear.

### Requirement: Failure prompt reflects the actual upper limit

The failed hint for a single file exceeding the limit SHALL indicates the actual configuration upper limit value, which cannot be coded hard.

#### Scenario: Entrance outside the range is not affected by the gear.

- **WHEN** After the single file limit is adjusted to 1024 MiB, the user sends a 201 MiB task attachment file from the computer
- **THEN** The computer transmission path is still rejected at a fixed 200 MiB, WeChat images are still rejected at a fixed 10 MiB limit at the protocol layer, and the behavior is the same as before the setting item was introduced.

#### Scenario: Tips for 512 MiB range

- **WHEN** The upper limit is 512 MiB file when user attaches a 600 MiB file
- **THEN** The failure message for this file in chat states 512 MiB (or equivalent readable capacity) instead of 200 MiB
