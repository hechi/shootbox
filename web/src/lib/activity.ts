// SPDX-License-Identifier: AGPL-3.0-only
import type { ActivityEvent } from "@/api/types";
import type { MessageKey, Translate } from "@/i18n";

type Data = Record<string, unknown>;

const str = (data: Data, key: string): string | undefined => {
  const v = data[key];
  return typeof v === "string" ? v : typeof v === "number" ? String(v) : undefined;
};

/** What an entry is about: the file name, or "3 photos" for an entry that stands for several. */
function what(t: Translate, event: ActivityEvent): string {
  const count = event.count ?? 1;
  if (count > 1) return t.plural("activity.photos", count);
  return str(event.data ?? {}, "asset") ?? t("activity.something");
}

/**
 * One mark that changed, for example `labels:green+blue`. Older entries have `label:green`, which is the same with
 * one color. Several marks at once are told as "reviewed".
 */
function reviewSentence(t: Translate, event: ActivityEvent, vars: Record<string, string>): string {
  const data = event.data ?? {};
  const fields = (str(data, "fields") ?? "").split(",").filter(Boolean);
  if (fields.length !== 1) return t("activity.reviewed", vars);
  const [name, value] = (fields[0] ?? "").split(":");
  switch (name) {
    case "label":
    case "labels": {
      const colors = (value ?? "").split("+").filter((c) => c && c !== "none");
      return colors.length > 0
        ? t("activity.labeled", {
            ...vars,
            label: colors.map((c) => t(`label.${c}` as MessageKey)).join(` ${t("activity.and")} `),
          })
        : t("activity.unlabeled", vars);
    }
    case "flag":
      return value && value !== "none"
        ? t("activity.flagged", { ...vars, flag: t(`flag.${value}` as MessageKey) })
        : t("activity.unflagged", vars);
    case "liked":
      return t(value === "true" ? "activity.liked" : "activity.unliked", vars);
    case "stars": {
      const stars = Number(str(data, "stars") ?? 0);
      return (event.count ?? 1) > 1 || !stars
        ? t("activity.reviewed", vars)
        : t("activity.rated", { ...vars, stars: t.plural("gallery.stars", stars) });
    }
    default:
      return t("activity.reviewed", vars);
  }
}

const simple: Partial<Record<ActivityEvent["type"], MessageKey>> = {
  "gallery.visited": "activity.visited",
  "asset.uploaded": "activity.uploaded",
  "asset.downloaded": "activity.downloaded",
  "comment.created": "activity.commented",
  "annotation.created": "activity.annotated",
  "revision.approved": "activity.approved",
  "revision.approval_withdrawn": "activity.withdrawn",
  "share.created": "activity.shared",
  "share.revoked": "activity.unshared",
};

/** An entry of the activity feed as a sentence: "Leia O. tagged 3 photos green." */
export function activitySentence(t: Translate, event: ActivityEvent): string {
  const vars = { actor: event.actor ?? "", what: what(t, event) };
  if (event.type === "review.changed") return reviewSentence(t, event, vars);
  if (event.type === "selection.sent") {
    return t("activity.selection", {
      ...vars,
      files: t.plural("activity.files", Number(str(event.data ?? {}, "files") ?? 0)),
    });
  }
  if (event.type === "revision.created") {
    return t("activity.revised", { ...vars, revision: str(event.data ?? {}, "revision") ?? "?" });
  }
  const key = simple[event.type];
  return t(key ?? "activity.other", vars);
}
