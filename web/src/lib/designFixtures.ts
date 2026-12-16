// SPDX-License-Identifier: AGPL-3.0-only
import type {
  AssetPicks,
  ClientFeedback,
  Collection,
  CollectionAsset,
  ShootPage,
  Inbox,
  TeamMember,
  Member,
  Branding,
  ActivityEvent,
  Annotation,
  ApiKey,
  Asset,
  AssetPage,
  ColorLabel,
  Comment,
  EventPage,
  ShareLink,
  ShootLookView,
  Revision,
} from "@/api/types";
import type { CardShoot } from "./shootCard";
import type { UploadPreset } from "./upload";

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

type Mark = { labels?: ColorLabel[]; stars?: number; likes?: number; comments?: number };

const marks: Mark[] = [
  { labels: ["green"], stars: 4, likes: 3 },
  { labels: ["yellow"], stars: 3 },
  { labels: ["green", "blue"], stars: 5 },
  { labels: ["red", "yellow", "purple"], stars: 2 },
  { stars: 4 },
  { labels: ["green"], stars: 5, likes: 5 },
  { stars: 3, comments: 2 },
  { labels: ["yellow"], stars: 1 },
  {},
  {},
  {},
  {},
];

/** The data of the reference screen 05. */
/** Screen 45: Han Solo's studio is dark with a yellow accent; this gallery has its own name and the Maritime theme. */
export const lookFixture: ShootLookView = {
  shootName: "Summer campaign",
  look: { studioName: "Han Solo Weddings", theme: "maritime" },
  studio: {
    theme: "dark",
    studioName: "Han Solo",
    accentColor: "#FFD84D",
    proofingCanvasBrightness: 50,
    showColorProfile: true,
    softProof: false,
    clientsMayChangeTheme: false,
  },
};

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
        labels: m.labels ?? [],
        likes: m.likes ?? 0,
        comments: m.comments ?? 0,
      },
    })),
    nextCursor: null,
    counts: {
      all: 248,
      starsFourUp: 64,
      labels: { red: 8, yellow: 7, green: 12, blue: 4, purple: 3 },
      labelled: 34,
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
      data: { fields: "labels:green", count: 3 },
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
        labels: i === 2 || i === 4 ? ["green"] : i === 7 ? ["yellow"] : [],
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
      labels: ["green"],
      likes: 5,
      mine: {
        assetId: `l${i + 1}`,
        version: 1,
        stars: 4,
        labels: ["green"],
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

/** Screen 37: four files on their way, two of them up. */
export const uploadFixture: UploadPreset = {
  over: true,
  items: [
    { name: "IMG_0501.jpg", size: 1000, state: "done", sent: 1000 },
    { name: "IMG_0502.jpg", size: 1000, state: "done", sent: 1000 },
    { name: "IMG_0503.jpg", size: 1000, state: "uploading", sent: 480 },
    { name: "IMG_0504.jpg", size: 1000, state: "queued", sent: 0 },
  ],
};

/** Screen 36: what the Info tab says about IMG_0406.jpg. */
export const infoAsset = {
  mimeType: "image/jpeg",
  size: 4_200_000,
  width: 3000,
  height: 2000,
  capturedAt: "2026-12-12T18:42:00Z",
  colorProfile: "sRGB IEC61966-2.1",
  createdAt: "2026-12-12T10:00:00Z",
  currentRevision: 3,
  caption: "Golden hour on the pier, before the crowd arrived.",
  tags: ["pier", "sunset"],
} satisfies Partial<Asset>;

/** The data of the reference screen 13: three versions of IMG_0406.jpg and the comments on them. */
export const versionsFixture = {
  shoot: { id: "summer", name: "Summer campaign" },
  asset: {
    id: "v6",
    shootId: "summer",
    kind: "photo",
    filename: "IMG_0406.jpg",
    state: "ready",
    width: 900,
    height: 560,
    createdAt: "2026-12-01T10:00:00Z",
  } satisfies Asset,
  revisions: [
    {
      number: 3,
      label: "Retouched",
      note: "Skin tone softened as requested. Sky left unchanged.",
      state: "ready",
      status: "awaiting-approval",
      approved: false,
      createdBy: "Han Solo",
      createdAt: "2026-12-10T10:00:00Z",
      resolvesCommentIds: ["k2"],
    },
    {
      number: 2,
      label: "Cropped tighter",
      state: "ready",
      status: "awaiting-approval",
      approved: false,
      createdBy: "Han Solo",
      createdAt: "2026-12-05T10:00:00Z",
      resolvesCommentIds: ["k1"],
    },
    {
      number: 1,
      label: "Original",
      state: "ready",
      status: "awaiting-approval",
      approved: false,
      createdBy: "Han Solo",
      createdAt: "2026-12-01T10:00:00Z",
    },
  ] satisfies Revision[],
  comments: [
    {
      id: "k1",
      assetId: "v6",
      revision: 1,
      author: "Leia O.",
      authorIsClient: true,
      body: "Can we crop tighter on the left?",
      resolved: true,
      resolvedInRevision: 2,
      createdAt: "2026-12-03T10:00:00Z",
    },
    {
      id: "k0",
      assetId: "v6",
      revision: 1,
      author: "Han Solo",
      authorIsClient: false,
      body: "Will do.",
      createdAt: "2026-12-03T11:00:00Z",
    },
    {
      id: "k2",
      assetId: "v6",
      revision: 2,
      author: "Leia O.",
      authorIsClient: true,
      body: "Skin tone is slightly too warm. Rest is great.",
      resolved: true,
      resolvedInRevision: 3,
      createdAt: "2026-12-06T10:00:00Z",
    },
  ] satisfies Comment[],
  annotations: [
    {
      id: "p1",
      assetId: "v6",
      revision: 1,
      author: "Leia O.",
      createdAt: "2026-12-03T10:00:00Z",
      shape: {
        type: "ellipse",
        color: "#e5483b",
        points: [
          [150 / 900, 156 / 560],
          [270 / 900, 246 / 560],
        ],
      },
    },
  ] satisfies Annotation[],
  gradients: {
    1: ["#8ECAE6", "#219EBC"],
    2: ["#9AD3EA", "#1E8FAE"],
    3: ["#B7E4F5", "#12708E"],
  } as Record<number, [string, string]>,
};

/** The data of the reference screen 11. */
export const activityFixture = {
  now: "2026-12-12T12:00:00Z",
  page: {
    unread: 7,
    nextCursor: null,
    items: [
      {
        id: "f1",
        type: "review.changed",
        shootId: "summer",
        shootName: "Summer campaign",
        actor: "Leia O.",
        actorKind: "client",
        count: 3,
        read: false,
        data: { fields: "labels:green", count: 3 },
        at: "2026-12-12T11:58:00Z",
      },
      {
        id: "f2",
        type: "comment.created",
        shootId: "summer",
        shootName: "Summer campaign",
        assetId: "a6",
        actor: "Lando C.",
        actorKind: "client",
        count: 1,
        read: false,
        data: { asset: "IMG_0406", count: 1 },
        at: "2026-12-12T11:46:00Z",
      },
      {
        id: "f3",
        type: "gallery.visited",
        shootId: "autumn",
        shootName: "Autumn lookbook",
        actor: "Naboo Couture",
        actorKind: "client",
        count: 1,
        read: false,
        data: {},
        at: "2026-12-12T11:00:00Z",
      },
      {
        id: "f4",
        type: "asset.downloaded",
        shootId: "wedding",
        shootName: "Skywalker wedding",
        actor: "Skywalker family",
        actorKind: "client",
        count: 48,
        read: true,
        data: { count: 48 },
        at: "2026-12-11T10:00:00Z",
      },
      {
        id: "f5",
        type: "asset.uploaded",
        shootId: "food",
        shootName: "Food truck festival",
        actor: "Rey Pike",
        actorKind: "team",
        count: 124,
        read: true,
        data: { count: 124 },
        at: "2026-12-11T09:00:00Z",
      },
    ],
  } satisfies EventPage,
  modes: {
    summer: "collaboration",
    autumn: "collaboration",
    wedding: "presentation",
    food: "collaboration",
  } as Record<string, "collaboration" | "presentation">,
};

/** The data of the reference screen 15. */
export const integrationsFixture = {
  now: "2026-12-12T12:00:00Z",
  origin: "https://pics.example.com",
  keys: [
    {
      id: "k1",
      name: "shootbox-cli (studio laptop)",
      scopes: ["read", "write"],
      createdAt: "2026-12-01T10:00:00Z",
      lastUsedAt: "2026-12-12T11:58:00Z",
    },
    {
      id: "k2",
      name: "Darktable plugin (planned)",
      scopes: ["read", "write", "labels"],
      createdAt: "2026-12-01T10:00:00Z",
      lastUsedAt: null,
    },
    {
      id: "k3",
      name: "Backup script",
      scopes: ["read"],
      createdAt: "2026-12-01T10:00:00Z",
      lastUsedAt: "2026-12-09T12:00:00Z",
    },
  ] satisfies ApiKey[],
};

/** The data of the reference screen 06: a link with a password and an end date. */
const clientReview = {
  id: "l1",
  shootId: "summer",
  label: "Client review",
  mode: "collaboration",
  peopleCount: 3,
  role: "client",
  url: "https://shootbox.app/s/summer-campaign-x7K2",
  permissions: {
    colorLabels: true,
    stars: true,
    likes: true,
    comments: true,
    annotations: true,
    clientUploads: false,
    downloads: false,
  },
  passwordProtected: false,
  watermark: false,
  useBranding: true,
  notifyOnActivity: true,
  guestsMayRegister: true,
  expiresAt: "2027-01-30T23:59:59Z",
  createdAt: "2026-12-01T10:00:00Z",
} satisfies ShareLink;

/** Screens 42 to 44: two links in use and two that ended. */
export const shareFixture = {
  link: clientReview,
  links: [
    clientReview,
    {
      ...clientReview,
      id: "l2",
      label: "Leia & family",
      mode: "presentation",
      peopleCount: 2,
      url: "https://shootbox.app/s/leia-family-9Qw1",
      permissions: { ...clientReview.permissions, downloads: true },
      passwordProtected: true,
      expiresAt: null,
      createdAt: "2026-11-30T10:00:00Z",
    },
    {
      ...clientReview,
      id: "l3",
      label: "First look",
      peopleCount: 1,
      revokedAt: "2026-11-20T10:00:00Z",
      createdAt: "2026-11-01T10:00:00Z",
    },
    {
      ...clientReview,
      id: "l4",
      label: "Agency",
      peopleCount: 0,
      revokedAt: "2026-11-21T10:00:00Z",
      createdAt: "2026-11-02T10:00:00Z",
    },
  ] satisfies ShareLink[],
};

/** The data of the reference screen 18: clip CLIP_0004.mp4, the third of six, stopped at 0:07 with a section selected. */
export function videoFixture(now: Date) {
  const minutesAgo = (m: number) => new Date(now.getTime() - m * 60_000).toISOString();
  const durations = [12000, 8000, 24000, 18000, 15000, 31000];
  const gradients: Record<string, [string, string]> = {
    v1: ["#e5483b", "#a02018"],
    v2: ["#f4a261", "#c9553a"],
    v3: ["#2a6f6a", "#10262a"],
    v4: ["#8fcbe6", "#2aa0c4"],
    v5: ["#b5839d", "#6d597a"],
    v6: ["#a0c95a", "#3f6b3a"],
  };
  const assets = durations.map((durationMs, i): Asset => ({
    id: `v${i + 1}`,
    shootId: "summer",
    kind: "video",
    filename: `CLIP_000${i + 2}.mp4`,
    state: "ready",
    durationMs,
    width: 1920,
    height: 1080,
    createdAt: "2026-12-12T10:00:00Z",
    review: {
      stars: 3,
      labels: ["green"],
      likes: 2,
      mine: {
        assetId: `v${i + 1}`,
        version: 1,
        stars: 3,
        labels: ["green"],
        flag: "yes",
        liked: true,
      },
    },
  }));
  const comments: Comment[] = [
    {
      id: "c2",
      assetId: "v3",
      author: "Lando C.",
      authorIsClient: true,
      body: "Music is too loud here. Can we lower it?",
      timecode: { startMs: 15000 },
      createdAt: minutesAgo(14),
    },
    {
      id: "c1",
      assetId: "v3",
      author: "Leia O.",
      authorIsClient: true,
      body: "Cut this moment shorter, the wave is too long.",
      timecode: { startMs: 7000, endMs: 9000 },
      createdAt: minutesAgo(2),
    },
    {
      id: "c3",
      assetId: "v3",
      author: "Han Solo",
      authorIsClient: false,
      body: "Got it. I will upload a v2 with a shorter cut.",
      createdAt: minutesAgo(0),
    },
  ];
  // the circle of screen 18, in fractions of the 960 by 520 player
  const annotations: Annotation[] = [
    {
      id: "n1",
      assetId: "v3",
      author: "Leia O.",
      createdAt: minutesAgo(2),
      note: "cut here",
      timecode: { startMs: 7000 },
      shape: {
        type: "ellipse",
        color: "#e5483b",
        points: [
          [600 / 960, 94 / 520],
          [790 / 960, 244 / 520],
        ],
      },
    },
  ];
  return { assets, current: assets[2]!, comments, annotations, gradients };
}

/** The data of the reference screen 09: the wall of six photos under the cover of "Summer campaign". */
export const presentationFixture = {
  studioName: "Han Solo",
  shootName: "Summer campaign",
  clientName: "Tatooine Sports",
  shootDate: "2026-06-12T10:00:00Z",
  coverAssetId: "cover",
  // widths 416, heights as on the screen
  page: {
    items: [340, 240, 240, 340, 300, 280].map((height, i): Asset => ({
      id: `p${i + 1}`,
      shootId: "summer",
      kind: "photo",
      filename: `IMG_04${String(i + 1).padStart(2, "0")}.jpg`,
      state: "ready",
      width: 416,
      height,
      createdAt: "2026-12-12T10:00:00Z",
    })),
    nextCursor: null,
    counts: { all: 248 },
  } satisfies AssetPage,
  gradients: {
    cover: ["#e5483b", "#6b1e1a"],
    p1: ["#2a9d8f", "#264653"],
    p2: ["#f4a261", "#c8553d"],
    p3: ["#f7c6b8", "#d9776a"],
    p4: ["#8ecae6", "#219ebc"],
    p5: ["#b5838d", "#6d597a"],
    p6: ["#e9c46a", "#f4a261"],
  } as Record<string, [string, string]>,
};

/** The data of the reference screen 16: the proofing theme chosen, the ICC and soft-proof switches on. */
export const appearanceFixture: Branding = {
  theme: "light-gray",
  studioName: "Han Solo",
  accentColor: "#FFD84D",
  proofingCanvasBrightness: 56,
  showColorProfile: true,
  softProof: true,
  clientsMayChangeTheme: false,
};

/**
 * The six photos of the phone screen 12, in its order: the second one has the green frame, none is hearted. They are
 * taken from the client fixture, whose pictures are in another order.
 */
export function phoneClientPage(page: AssetPage): AssetPage {
  const byId = new Map(page.items.map((a) => [a.id, a]));
  const order = ["c1", "c2", "c4", "c6", "c7", "c5"];
  return {
    ...page,
    items: order.map((id, i) => ({
      ...byId.get(id)!,
      review: { stars: 0, labels: i === 1 ? ["green"] : [], likes: 0 },
    })),
  };
}

/** The data of the reference screen 17: Han, Rey, Leia with an account, and Lando as a guest. */
export const peopleFixture: Member[] = [
  {
    id: "u1",
    kind: "team",
    role: "owner",
    displayName: "Han Solo",
    email: "han@rebels.example",
    isYou: true,
    hasAccount: true,
    isGuest: false,
  },
  {
    id: "u2",
    kind: "team",
    role: "collaborator",
    displayName: "Rey P.",
    email: "rey@rebels.example",
    isYou: false,
    hasAccount: true,
    isGuest: false,
  },
  {
    id: "u3",
    kind: "member",
    role: "client",
    displayName: "Leia O.",
    email: "leia@alderaan.example",
    isYou: false,
    hasAccount: true,
    isGuest: false,
  },
  {
    id: "g1",
    kind: "guest",
    role: "client",
    displayName: "Lando C.",
    isYou: false,
    hasAccount: false,
    isGuest: true,
  },
];

/** The data of the reference screen 20: Han (owner, you), Poe (admin), Rey, Finn (disabled) and a waiting invitation. */
export const teamFixture: TeamMember[] = [
  {
    id: "t1",
    displayName: "Han Solo",
    email: "han@rebels.example",
    role: "owner",
    status: "active",
    isYou: true,
  },
  {
    id: "t2",
    displayName: "Poe D.",
    email: "poe@rebels.example",
    role: "admin",
    status: "active",
    isYou: false,
  },
  {
    id: "t3",
    displayName: "Rey P.",
    email: "rey@rebels.example",
    role: "collaborator",
    status: "active",
    isYou: false,
  },
  {
    id: "t4",
    displayName: "Finn T.",
    email: "finn@rebels.example",
    role: "collaborator",
    status: "disabled",
    isYou: false,
  },
  {
    id: "t5",
    displayName: "luke@rebels.example",
    email: "luke@rebels.example",
    role: "collaborator",
    status: "invited",
    isYou: false,
    expiresAt: "2026-12-27T10:00:00Z",
  },
];

/** The data of the reference screen 21: four comments and a selection. */
export const inboxFixture: { inbox: Inbox; now: string } = {
  now: "2026-12-14T12:00:00Z",
  inbox: {
    counts: { all: 5, comments: 4, selections: 1 },
    items: [
      {
        id: "i1",
        kind: "comment",
        actor: "Lando C.",
        shootId: "s1",
        shootName: "Summer campaign",
        assetId: "a1",
        assetName: "IMG_0406",
        text: "Can we crop tighter on the left?",
        at: "2026-12-14T11:46:00Z",
      },
      {
        id: "i2",
        kind: "selection",
        actor: "Leia O.",
        clientId: "c-leia",
        shootId: "s1",
        shootName: "Summer campaign",
        files: 12,
        at: "2026-12-14T10:00:00Z",
      },
      {
        id: "i3",
        kind: "comment",
        actor: "Leia O.",
        shootId: "s1",
        shootName: "Summer campaign",
        assetId: "a2",
        assetName: "IMG_0412",
        text: "Love this one, can it be warmer?",
        at: "2026-12-13T12:00:00Z",
      },
      {
        id: "i4",
        kind: "comment",
        actor: "Naboo Couture",
        shootId: "s2",
        shootName: "Autumn lookbook",
        assetId: "a3",
        assetName: "IMG_0091",
        text: "Remove the sign here",
        at: "2026-12-13T09:00:00Z",
      },
      {
        id: "i5",
        kind: "comment",
        actor: "Skywalker family",
        shootId: "s3",
        shootName: "Skywalker wedding",
        assetId: "a4",
        assetName: "IMG_0150",
        text: "Can we get this one in black and white too?",
        at: "2026-12-12T12:00:00Z",
      },
    ],
  },
};

/** The data of the reference screen 22: four archived shoots. */
export const archiveFixture: { page: ShootPage; covers: Record<string, string> } = {
  page: {
    items: [
      ["a1", "Skywalker wedding", "Private client", 312, "2026-11-03T12:00:00Z", "presentation"],
      [
        "a2",
        "Food truck festival",
        "Mos Eisley Eats",
        124,
        "2026-10-18T12:00:00Z",
        "collaboration",
      ],
      ["a3", "Spring lookbook", "Naboo Couture", 86, "2026-09-02T12:00:00Z", "collaboration"],
      ["a4", "Mos Espa portraits", "Tatooine Sports", 41, "2026-06-14T12:00:00Z", "collaboration"],
    ].map(([id, name, clientName, assetCount, updatedAt, mode]) => ({
      id: id as string,
      name: name as string,
      clientName: clientName as string,
      mode: mode as "collaboration" | "presentation",
      status: "archived" as const,
      assetCount: assetCount as number,
      enabledTools: {},
      createdAt: "2026-01-10T12:00:00Z",
      updatedAt: updatedAt as string,
    })),
    nextCursor: null,
  },
  covers: { a1: "#2e2e34", a2: "#34343a", a3: "#2b2b31", a4: "#34343a" },
};

const coll = (
  id: string,
  name: string,
  photoCount: number,
  shootCount: number,
  updatedAt: string,
): Collection => ({
  id,
  name,
  photoCount,
  shootCount,
  coverAssetIds: [],
  createdAt: "2026-01-10T12:00:00Z",
  updatedAt,
});

/** The data of the reference screens 23 to 25: five collections. */
export const collectionsFixture: {
  now: string;
  items: Collection[];
  covers: Record<string, string[]>;
} = {
  now: "2026-12-14T12:00:00Z",
  items: [
    coll("c1", "Portfolio 2026", 48, 9, "2026-12-12T12:00:00Z"),
    coll("c2", "Weddings, best of", 36, 6, "2026-11-20T12:00:00Z"),
    coll("c3", "Food and festivals", 24, 4, "2026-11-01T12:00:00Z"),
    coll("c4", "Fashion lookbooks", 18, 3, "2026-10-12T12:00:00Z"),
    coll("c5", "Portraits", 31, 5, "2026-09-02T12:00:00Z"),
  ],
  covers: {
    c1: ["#c0392b", "#e8834a", "#2a9d8f", "#8e6b8a"],
    c2: ["#f0c27b", "#e9a8a0", "#7fb8d8", "#b7c86a"],
    c3: ["#2a9d8f", "#e8834a", "#c0392b", "#f0c27b"],
    c4: ["#8e6b8a", "#7fb8d8", "#e9a8a0", "#2a9d8f"],
    c5: ["#b7c86a", "#c0392b", "#8e6b8a", "#e8834a"],
  },
};

/** The photos of the first collection, with the colours of their pictures. */
export const collectionFixture: {
  collection: Collection;
  photos: CollectionAsset[];
  covers: Record<string, string>;
} = (() => {
  const rows: [string, string, string, string][] = [
    ["IMG_0401.jpg", "Summer campaign", "#c0392b", "p1"],
    ["IMG_0188.jpg", "Skywalker wedding", "#e8834a", "p2"],
    ["IMG_0912.jpg", "Food truck festival", "#2a9d8f", "p3"],
    ["IMG_0057.jpg", "Spring lookbook", "#8e6b8a", "p4"],
    ["IMG_0405.jpg", "Summer campaign", "#f0c27b", "p5"],
    ["IMG_0233.jpg", "Mos Espa portraits", "#7fb8d8", "p6"],
    ["IMG_0301.jpg", "Skywalker wedding", "#e9a8a0", "p7"],
    ["IMG_0644.jpg", "Autumn lookbook", "#b7c86a", "p8"],
  ];
  return {
    collection: coll("c1", "Portfolio 2026", 48, 9, "2026-12-12T12:00:00Z"),
    photos: rows.map(([filename, shootName, , assetId], i) => ({
      assetId: assetId!,
      filename: filename!,
      kind: "photo" as const,
      shootId: `s${i}`,
      shootName: shootName!,
      addedAt: "2026-12-12T12:00:00Z",
    })),
    covers: Object.fromEntries(rows.map(([, , colour, assetId]) => [assetId!, colour!])),
  };
})();

/** The two versions of the photo of screen 26, as a client sees them: the second waits for approval. */
export const clientVersionsFixture: Revision[] = [
  {
    number: 2,
    state: "ready",
    status: "awaiting-approval",
    approved: false,
    createdBy: "Han S.",
    createdAt: "2026-12-12T10:00:00Z",
  },
  {
    number: 1,
    state: "ready",
    status: "changes-requested",
    approved: false,
    createdBy: "Han S.",
    createdAt: "2026-12-10T10:00:00Z",
  },
];

/** Screen 29: what four clients chose on one photo, as the photographer sees it. */
export const clientFeedbackFixture: AssetPicks = {
  feedback: {
    average: 4.3,
    rated: 3,
    likes: 3,
    labels: { red: 1, yellow: 0, green: 2, blue: 0, purple: 0 },
    flags: { yes: 1, maybe: 1, no: 1 },
    clients: 4,
  },
  quiet: ["Luke S."],
  items: [
    {
      actor: "Han S.",
      actorKind: "team",
      state: { assetId: "a6", version: 1, stars: 3, labels: ["red"] },
    },
    {
      actor: "Leia O.",
      actorKind: "client",
      state: { assetId: "a6", version: 1, stars: 5, labels: ["green"], flag: "yes", liked: true },
    },
    {
      actor: "Lando C.",
      actorKind: "client",
      state: { assetId: "a6", version: 1, stars: 4, labels: ["green"], flag: "maybe", liked: true },
    },
    {
      actor: "Chewie",
      actorKind: "client",
      state: { assetId: "a6", version: 1, stars: 4, labels: ["red"], flag: "no", liked: true },
    },
  ],
};

/** Screen 30: the files of the gallery with what the clients chose, 12 of them marked by Leia O. */
export function clientSelectionFixture(page: AssetPage): AssetPage {
  const marks: ClientFeedback[] = [
    { average: 4.3, rated: 3, likes: 3, labels: {}, flags: { yes: 2, maybe: 0, no: 0 } },
    { average: 5, rated: 1, likes: 1, labels: {}, flags: { yes: 0, maybe: 1, no: 0 } },
    { average: 3.5, rated: 2, likes: 0, labels: {}, flags: { yes: 0, maybe: 0, no: 1 } },
  ];
  return {
    ...page,
    items: page.items.map((a, i) => ({
      ...a,
      review: { stars: 0, likes: 0, comments: 0, ...a.review, clients: marks[i % marks.length] },
    })),
    counts: {
      ...page.counts!,
      markedByClients: 12,
      clients: [
        { id: "c-leia", name: "Leia O.", files: 12 },
        { id: "c-lando", name: "Lando C.", files: 9 },
      ],
    },
  };
}
