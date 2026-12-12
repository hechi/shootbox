// SPDX-License-Identifier: AGPL-3.0-only
import type { ActivityEvent, Annotation, Asset, AssetPage, ColorLabel, Comment } from "@/api/types";
import type { CardShoot } from "./shootCard";

/**
 * The data of the reference screen 03, for checking the layout against the picture. The page that uses it exists
 * only when SHOOTBOX_DESIGN_FIXTURES=1.
 */
export const dashboardFixture: {
  shoots: CardShoot[];
  gradients: Record<string, [string, string]>;
} = {
  shoots: [
    {
      id: "summer",
      name: "Summer campaign",
      clientName: "Tatooine Sports",
      mode: "collaboration",
      status: "collaborating",
      assetCount: 248,
      stats: { likes: 42, selected: 12, comments: 8 },
      live: true,
    },
    {
      id: "wedding",
      name: "Skywalker wedding",
      clientName: "Private client",
      mode: "presentation",
      status: "delivered",
      assetCount: 612,
      stats: { downloads: 3 },
    },
    {
      id: "autumn",
      name: "Autumn lookbook",
      clientName: "Naboo Couture",
      mode: "collaboration",
      status: "collaborating",
      assetCount: 134,
      stats: { likes: 18, selected: 6, comments: 2 },
    },
    {
      id: "food",
      name: "Food truck festival",
      clientName: "Mos Eisley Eats",
      mode: "collaboration",
      status: "draft",
      assetCount: 380,
      stats: { uploadProgress: 0.64 },
    },
    {
      id: "product",
      name: "Product shots Q4",
      clientName: "Kamino Aquatics",
      mode: "presentation",
      status: "presenting",
      assetCount: 96,
      stats: { passwordProtected: true },
    },
    {
      id: "portrait",
      name: "Portrait series",
      clientName: "Personal",
      mode: "collaboration",
      status: "draft",
      assetCount: 58,
    },
  ],
  gradients: {
    summer: ["#E5483B", "#9E1F1A"],
    wedding: ["#2A9D8F", "#264653"],
    autumn: ["#F4A261", "#C8553D"],
    food: ["#E9C46A", "#F4A261"],
    product: ["#8ECAE6", "#219EBC"],
    portrait: ["#B5838D", "#6D597A"],
  },
};

const galleryGradients: [string, string][] = [
  ["#E5483B", "#9E1F1A"],
  ["#F4A261", "#C8553D"],
  ["#F7C6B8", "#D9776A"],
  ["#2A9D8F", "#264653"],
  ["#E9C46A", "#F4A261"],
  ["#8ECAE6", "#219EBC"],
  ["#B5838D", "#6D597A"],
  ["#A7C957", "#386641"],
  ["#9E1F1A", "#E5483B"],
  ["#C8553D", "#F4A261"],
  ["#264653", "#2A9D8F"],
  ["#6D597A", "#B5838D"],
];

type Mark = { label?: ColorLabel; stars?: number; likes?: number; comments?: number };

const marks: Mark[] = [
  { label: "green", stars: 4, likes: 3 },
  { label: "yellow", stars: 3 },
  { label: "green", stars: 5 },
  { label: "red", stars: 2 },
  { stars: 4 },
  { label: "green", stars: 5, likes: 5 },
  { stars: 3, comments: 2 },
  { label: "yellow", stars: 1 },
  {},
  {},
  {},
  {},
];

/** The data of the reference screen 05. */
export const galleryFixture = {
  shoot: { id: "summer", name: "Summer campaign", badge: "collaboration" as const },
  page: {
    items: marks.map((m, i): Asset => ({
      id: `a${i + 1}`,
      shootId: "summer",
      kind: i === 11 ? "video" : "photo",
      filename: i < 8 ? `IMG_04${String(i + 1).padStart(2, "0")}.jpg` : "",
      state: "ready",
      durationMs: i === 11 ? 24_000 : undefined,
      createdAt: "2026-12-12T10:00:00Z",
      review: {
        stars: m.stars ?? 0,
        label: m.label ?? null,
        likes: m.likes ?? 0,
        comments: m.comments ?? 0,
      },
    })),
    nextCursor: null,
    counts: {
      all: 248,
      starsFourUp: 64,
      labels: { red: 8, yellow: 7, green: 12, blue: 4, purple: 3 },
      flags: { yes: 12, maybe: 9, no: 4 },
      liked: 42,
      withComments: 8,
      video: 6,
    },
  } satisfies AssetPage,
  gradients: Object.fromEntries(galleryGradients.map((g, i) => [`a${i + 1}`, g])),
  viewers: ["Leia O."],
  activity: [
    {
      id: "e1",
      type: "review.changed",
      shootId: "summer",
      actor: "Leia",
      actorKind: "client",
      count: 3,
      data: { fields: "label:green", count: 3 },
      at: "2026-12-12T10:00:00Z",
    },
    {
      id: "e2",
      type: "review.changed",
      shootId: "summer",
      actor: "Lando",
      actorKind: "client",
      count: 1,
      data: { fields: "liked:true", asset: "IMG_0412", count: 1 },
      at: "2026-12-12T09:59:00Z",
    },
  ] satisfies ActivityEvent[],
  selected: "a6",
};

/** The data of the reference screen 07 (the client's own marks). */
export const clientFixture = {
  studioName: "Han Solo",
  shootName: "Summer campaign",
  guestName: "Leia O.",
  page: {
    items: galleryGradients.slice(0, 11).map((_, i): Asset => ({
      id: `c${i + 1}`,
      shootId: "summer",
      kind: i === 10 ? "video" : "photo",
      filename: `IMG_04${String(i + 1).padStart(2, "0")}.jpg`,
      state: "ready",
      durationMs: i === 10 ? 24_000 : undefined,
      createdAt: "2026-12-12T10:00:00Z",
      review: {
        stars: i === 1 ? 4 : 0,
        label: i === 2 || i === 4 ? "green" : i === 7 ? "yellow" : null,
        likes: i === 0 || i === 2 ? 1 : 0,
      },
    })),
    nextCursor: null,
    counts: {
      all: 248,
      starsFourUp: 64,
      labels: { green: 2, yellow: 1 },
      flags: {},
      liked: 2,
      withComments: 0,
      video: 6,
      marked: 12,
    },
  } satisfies AssetPage,
  gradients: Object.fromEntries(galleryGradients.slice(0, 11).map((g, i) => [`c${i + 1}`, g])),
  hovered: "c2",
};

/** The data of the reference screens 08 and 14: the sixth file of the shoot, with its marks and two comments. */
export function lightboxFixture(now: Date) {
  const minutesAgo = (m: number) => new Date(now.getTime() - m * 60_000).toISOString();
  const assets = galleryGradients.slice(0, 8).map((_, i): Asset => ({
    id: `l${i + 1}`,
    shootId: "summer",
    kind: "photo",
    filename: `IMG_04${String(i + 1).padStart(2, "0")}.jpg`,
    state: "ready",
    colorProfile: "sRGB IEC61966-2.1",
    createdAt: "2026-12-12T10:00:00Z",
    review: {
      stars: 4,
      label: "green",
      likes: 5,
      mine: {
        assetId: `l${i + 1}`,
        version: 1,
        stars: 4,
        label: "green",
        flag: "yes",
        liked: true,
      },
    },
  }));
  const comments: Comment[] = [
    {
      id: "c1",
      assetId: "l6",
      author: "Leia O.",
      authorIsClient: true,
      body: "Love this one. Can we crop tighter on the left?",
      createdAt: minutesAgo(2),
    },
    {
      id: "c2",
      assetId: "l6",
      author: "Han Solo",
      authorIsClient: false,
      body: "Sure, I will send a retouched crop.",
      createdAt: minutesAgo(0),
    },
  ];
  // the circle and the arrow of screen 08, in fractions of the 960 by 640 picture
  const annotations: Annotation[] = [
    {
      id: "n1",
      assetId: "l6",
      author: "Leia O.",
      createdAt: minutesAgo(2),
      shape: {
        type: "ellipse",
        color: "#e5483b",
        points: [
          [480 / 960, 144 / 640],
          [720 / 960, 334 / 640],
        ],
      },
    },
    {
      id: "n2",
      assetId: "l6",
      author: "Leia O.",
      createdAt: minutesAgo(2),
      note: "crop tighter here",
      shape: {
        type: "freehand",
        color: "#e5483b",
        points: [
          [510 / 960, 314 / 640],
          [400 / 960, 414 / 640],
        ],
      },
    },
  ];
  return {
    assets,
    current: assets[5]!,
    comments,
    annotations,
    gradients: Object.fromEntries(galleryGradients.slice(0, 8).map((g, i) => [`l${i + 1}`, g])),
  };
}
