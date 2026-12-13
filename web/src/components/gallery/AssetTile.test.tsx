// SPDX-License-Identifier: AGPL-3.0-only
import type { Asset } from "@/api/types";
import { createT } from "@/i18n";
import { fireEvent, render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { AssetTile } from "./AssetTile";

const t = createT("en");
const asset = {
  id: "a1",
  shootId: "s1",
  kind: "photo",
  filename: "IMG_0401.jpg",
  state: "ready",
  currentRevision: 1,
} as Asset;
const view = { names: true, ratings: true };

describe("AssetTile", () => {
  it("has a + for the collections only when the person may use them", () => {
    const { rerender } = render(
      <ul>
        <AssetTile t={t} asset={asset} view={view} selected focusable onSelect={() => {}} />
      </ul>,
    );
    expect(screen.queryByRole("button", { name: /collection/ })).toBeNull();
    const onCollect = vi.fn();
    rerender(
      <ul>
        <AssetTile
          t={t}
          asset={asset}
          view={view}
          selected
          focusable
          onSelect={() => {}}
          onCollect={onCollect}
        />
      </ul>,
    );
    fireEvent.click(screen.getByRole("button", { name: "Add IMG_0401.jpg to a collection" }));
    expect(onCollect).toHaveBeenCalledTimes(1);
    expect((onCollect.mock.calls[0]![0] as HTMLElement).getAttribute("data-asset")).toBe("a1");
  });

  it("asks for the picture of the current version, so a new version shows at once", () => {
    const { container, rerender } = render(
      <ul>
        <AssetTile
          t={t}
          asset={{ ...asset, currentRevision: 3 }}
          view={view}
          selected={false}
          focusable
          onSelect={() => {}}
        />
      </ul>,
    );
    expect(container.querySelector("img")?.getAttribute("src")).toBe(
      "/v1/assets/a1/renditions/thumb?revision=3",
    );
    rerender(
      <ul>
        <AssetTile
          t={t}
          asset={{ ...asset, currentRevision: 4 }}
          view={view}
          selected={false}
          focusable
          onSelect={() => {}}
        />
      </ul>,
    );
    expect(container.querySelector("img")?.getAttribute("src")).toBe(
      "/v1/assets/a1/renditions/thumb?revision=4",
    );
  });
});
