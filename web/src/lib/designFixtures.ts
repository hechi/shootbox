// SPDX-License-Identifier: AGPL-3.0-only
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
