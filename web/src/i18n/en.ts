// SPDX-License-Identifier: AGPL-3.0-only

/**
 * All texts of the interface. Pages and components use the keys, never the text. To add a language, add a catalog
 * with the same keys next to this one and list it in `index.ts`. Plurals have a `.one` and an `.other` key.
 */
export const en = {
  "app.name": "shootbox",

  "nav.shoots": "Shoots",
  "nav.inbox": "Inbox",
  "nav.collections": "Collections",
  "nav.activity": "Activity",
  "nav.archive": "Archive",
  "nav.team": "Team",
  "nav.settings": "Settings",
  "nav.unavailable": "Not available yet",
  "nav.unread": "{count} unread",

  "storage.label": "Storage",
  "storage.used": "{size} used",
  "storage.usedOf": "{used} of {quota}",

  "dashboard.title": "Shoots",
  "dashboard.search": "Search shoots, clients, tags",
  "dashboard.new": "+ New shoot",
  "dashboard.more": "Show more shoots",
  "dashboard.none": "No shoot matches.",
  "dashboard.empty.title": "No shoots yet",
  "dashboard.empty.text": "Create a shoot, upload your files and share a link with your client.",

  "filter.all": "All {count}",
  "filter.collaborating": "Collaborating {count}",
  "filter.presenting": "Presenting {count}",
  "filter.needsReview": "Needs review {count}",
  "filter.label": "Filter shoots",

  "shoot.badge.collaboration": "Collaborating",
  "shoot.badge.presentation": "Presentation",
  "shoot.badge.draft": "Draft",
  "shoot.noClient": "No client",
  "shoot.files.one": "{count} file",
  "shoot.files.other": "{count} files",
  "shoot.likes.one": "{count} like",
  "shoot.likes.other": "{count} likes",
  "shoot.selected.one": "{count} selected",
  "shoot.selected.other": "{count} selected",
  "shoot.comments.one": "{count} comment",
  "shoot.comments.other": "{count} comments",
  "shoot.downloads.one": "{count} download",
  "shoot.downloads.other": "{count} downloads",
  "shoot.delivered": "Delivered, {downloads}",
  "shoot.uploading": "Upload in progress, {percent}%",
  "shoot.draft": "Draft, not shared yet",
  "shoot.password": "Password protected",
  "shoot.live": "Someone is in this shoot right now",

  "error.title": "Something went wrong",
  "error.text": "The page could not be loaded. Check that the server is running, then try again.",
  "error.retry": "Try again",
  "login.title": "Sign in",
  "login.email": "Email",
  "login.password": "Password",
  "login.submit": "Sign in",
  "login.failed": "Email or password is wrong.",
  "login.limited": "Too many attempts. Try again in a few minutes.",
  "login.unreachable": "The server cannot be reached.",
  "notFound.title": "There is nothing here",
  "notFound.back": "Back to the shoots",
} as const;
