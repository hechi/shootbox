// SPDX-License-Identifier: AGPL-3.0-only
import type {
  ActivityEvent,
  AssetPage,
  Collection,
  ReviewTools,
  ShareLink,
  ShootMode,
} from "@/api/types";
import type { Translate } from "@/i18n";
import { gallerySearch, type GalleryQuery } from "@/lib/gallery";
import type { Badge } from "@/lib/shootCard";
import { ArchiveShoot } from "@/components/archive/ArchiveShoot";
import type { ShootLookView } from "@/api/types";
import type { UploadPreset } from "@/lib/upload";
import { AddFilesArea } from "./AddFiles";
import { AssetGrid } from "./AssetGrid";
import { ClientBanner } from "./ClientBanner";
import { FilterPanel } from "./FilterPanel";
import styles from "./Gallery.module.css";
import { GalleryHeader } from "./GalleryHeader";
import { GalleryLookEntry } from "./GalleryLook";
import { GalleryViewProvider } from "./GalleryView";

/** The photographer's view of one shoot (screen 05). */
export function Gallery({
  t,
  shoot,
  query,
  apiQuery,
  page,
  viewers,
  activity,
  gradients,
  initialSelected,
  sharePreset,
  shareView,
  shareEnd,
  canArchive = false,
  canCollect = false,
  collectPreset,
  sentAt,
  canManage = false,
  pickedPreset,
  removePreset,
  uploadPreset,
  lookCustom = false,
  lookPreset,
}: {
  t: Translate;
  shoot: { id: string; name: string; badge: Badge | null; mode: ShootMode; tools: ReviewTools };
  sharePreset?: ShareLink[];
  shareView?: "people" | "link";
  /** For design checks: the question before ending the link is open (screen 44). */
  shareEnd?: boolean;
  query: GalleryQuery;
  /** The query of the first page, for loading more. */
  apiQuery: string;
  page: AssetPage;
  viewers: string[];
  activity: ActivityEvent[];
  gradients?: Record<string, [string, string]>;
  initialSelected?: string;
  /** The person may archive the shoot, and it is not archived yet. */
  canArchive?: boolean;
  /** The person may add files to collections. */
  canCollect?: boolean;
  /** For design checks: the add menu of one file is open, with this data. */
  collectPreset?: { assetId: string; collections: Collection[]; memberOf: string[] };
  /** When the client sent their selection, if the person came from the inbox. */
  sentAt?: string;
  /** The person may add and remove files. */
  canManage?: boolean;
  /** For design checks: these files are picked (screen 34). */
  pickedPreset?: string[];
  /** For design checks: the question before removing them is open (screen 35). */
  removePreset?: boolean;
  /** For design checks: files on their way, with the drop zone shown (screen 37). */
  uploadPreset?: UploadPreset;
  /** The shoot has a look of its own (the row says so). */
  lookCustom?: boolean;
  /** For design checks: the look of the gallery is open (screen 45), with this data. */
  lookPreset?: ShootLookView;
}) {
  const filtered = query.filter.kind !== "all";
  return (
    <GalleryViewProvider>
      <AddFilesArea
        shootId={shoot.id}
        shootName={shoot.name}
        enabled={canManage}
        preset={uploadPreset}
      >
        <div className={styles.page}>
          <GalleryHeader
            t={t}
            name={shoot.name}
            badge={shoot.badge}
            viewers={viewers}
            shootId={shoot.id}
            mode={shoot.mode}
            tools={shoot.tools}
            sharePreset={sharePreset}
            shareView={shareView}
            shareEnd={shareEnd}
            hasFiles={(page.counts?.all ?? page.items.length) > 0}
          />
          <div className={styles.body}>
            <FilterPanel
              t={t}
              shootId={shoot.id}
              query={query}
              counts={page.counts}
              activity={activity}
              archive={canArchive ? <ArchiveShoot shootId={shoot.id} /> : undefined}
              look={
                canManage ? (
                  <GalleryLookEntry
                    shootId={shoot.id}
                    custom={lookCustom}
                    initialOpen={Boolean(lookPreset)}
                    preset={lookPreset}
                  />
                ) : undefined
              }
            />
            <main className={styles.main}>
              <ClientBanner
                t={t}
                shootId={shoot.id}
                query={query}
                counts={page.counts}
                sentAt={sentAt}
              />
              <AssetGrid
                shootId={shoot.id}
                page={page}
                query={apiQuery}
                gradients={gradients}
                initialSelected={initialSelected}
                canCollect={canCollect}
                collectPreset={collectPreset}
                openBase={`/shoots/${shoot.id}/a/`}
                openSearch={gallerySearch(query)}
                clientView={query.filter.kind === "clients"}
                emptyText={t(filtered ? "gallery.none" : "gallery.empty")}
                canRemove={canManage}
                initialPicked={pickedPreset}
                removePreset={removePreset}
              />
            </main>
          </div>
        </div>
      </AddFilesArea>
    </GalleryViewProvider>
  );
}
