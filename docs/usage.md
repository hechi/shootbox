# Using ShootBox

This page is for the photographer and the team. Install it first: [Install and run](deploy.md).

## Roles

| Role | Can |
|---|---|
| owner, admin | Everything, including team, settings, archive and delete |
| collaborator | Create and edit shoots, upload, review, share |
| client | Reviews through a share link (or an account), no access to the team's side |

Invite people under **Team**. A person who got a share link and wants an account can make one from the link.

## A shoot

1. Press **New shoot**. Give it a name and the client's name, and choose the mode: *collaboration* (clients review) or *presentation* (clients look and download).
2. Upload photos (JPG is the proofing format) and MP4 clips. Thumbnails, previews and video versions are made for you. Your originals are never changed.
3. Later you add more files with **+ Add files** in the bar of the shoot, or by dropping them on the gallery. They upload while you keep working; a card at the bottom right shows how far each file is.
4. In the gallery you can filter by stars, color labels, flag, hearts, comments or video (switch on several colors and you see the photos that have any of them), sort by name, date or hearts, and hide file names or ratings. Arrow keys move the selection and Enter opens the lightbox.

### Several files, renaming, removing

Shift-click picks every file from the last one you clicked; Cmd-click (Ctrl on Windows and Linux) adds or takes away one file. A bar then offers **Add to collection**, **Download** (one ZIP, up to 100 files) and **Remove…**. Escape or **Clear** lets the files go.

Removing is permanent: the file, all its versions, comments and drawings and what clients marked on it are deleted. ShootBox asks first and names the files. There is no trash.

In the lightbox, the **Info** tab shows what the file is and lets you change its name (the extension stays, and no other file of the shoot may have the name), a **caption** that clients see, and **tags** that only your team sees. **Save** keeps the changes; downloads and Darktable sync use the new name. **Remove file…** is there too.

## Share it

Press **Share** in a shoot. The dialog lists the people with access and the links of the shoot. A shoot can have several links, for example one for the client and one for their family. **+ New link** makes one and opens its settings; **Settings** on a link opens them again. Each link has a name, a role (client or collaborator), its own mode (Collaboration or Presentation), the tools it gets (stars, color labels, comments, drawings on the photo, uploads, downloads), and optionally a password and an end day. A chosen flag is green for Yes, yellow for Maybe and red for No; to have all three green, switch off **Colored flags** in the settings of a link (this holds for the whole shoot). Each link shows how many people opened it. **Copy link** copies the address to send. **End this link…** ends it at once; the marks and comments made with it stay, and ended links are folded away under the list.

A client opens the link, enters a name, and reviews. They never need an account.

## What clients do

Clients rate (1 to 5 stars), give a photo one or several color labels (click a color to add it, click again to take it away), flag it Yes, Maybe or No, like it, comment, and draw on the photo. In the lightbox, **Hide scribbles** (or S) shows the photo without the drawings for the visit, and **Fullscreen** (or F) shows it alone on the screen: Escape leaves full screen, the arrow keys go on to the next photo. When they are done they press **Send selection**.

Two people can review on the same computer. Clicking the name at the top opens a menu: **+ Someone else** asks for another name, and each person who joined in this browser is listed there, so they can switch back to their own marks. **Change my name** fixes the name, and the photographer sees the new one. **Leave on this browser** makes the browser forget a person; their marks stay with the photographer but can no longer be changed from there.

## Inbox and activity

- **Inbox** lists what needs an answer: unresolved client comments and selections that were sent. Reply goes to the photo. **Resolve** takes a comment out. **Open selection** opens the shoot with only the files that client marked.
- **Activity** is the live feed of what happened in your shoots.
- Inside a shoot you see who is viewing it right now.

## Client feedback

In the lightbox, under your own marks, **Client feedback** shows what the clients chose on that photo: the average rating, how many clients chose each color (hover for names), the hearts, and each client's rating and Yes, Maybe or No. Clients who marked nothing are listed as such. It always shows the clients' current marks, and never your own.

In the gallery, **Marked by clients** in the filter list shows only files the clients marked. Pick one client to see their files. The captions under the files then read like "★ 4.3 · ♥ 3 · 2 Yes".

## Versions

Upload an edited file as a new version of a photo (in the lightbox, or with the command line client). Clients see the newest version, can compare, and can approve it. Link the version to the comments it answers.

## Collections

A collection gathers photos from several shoots for the team. Collections are not visible to clients. Add photos from the menu on a tile.

## Delivery

**Download all** makes a ZIP of the shoot. Downloads use signed links.

## Archive

An owner or admin can archive a shoot, bring it back, or delete it for good.

## Looks

- **Settings, Appearance:** the theme (dark, light, light gray for proofing, maritime), accent color and studio name that **clients** see. **Preview as client** shows it before you save.
- **Gallery look** (the left panel of a gallery, under GALLERY): one gallery can have its own title, studio name, theme, accent color, background brightness and ICC line. What you leave as the studio's keeps following Settings, Appearance. Every link to the gallery shows it, except that a link with **Your branding** off keeps the default look (the gallery title still shows). **Reset to studio look** takes it all back.
- **Profile:** how ShootBox looks for **you**.

## Darktable

The command line client pulls ratings and color labels into Darktable's `.xmp` sidecar files and pushes your changes back. See [cli/README.md](../cli/README.md). A Darktable plugin is planned and does not exist yet.
