// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import type { Annotation, Shape } from "@/api/types";
import { clamp01, notePlace, shapePath, simplify } from "@/lib/lightbox";
import { useRef, useState, type PointerEvent } from "react";
import styles from "./Lightbox.module.css";

const VIEW = 1000;

/**
 * The drawings on a picture, and the pen. Coordinates are fractions of the picture, so the drawing fits any size the
 * picture is shown at. The overlay has the same box as the picture.
 */
export function Annotations({
  items,
  aspect,
  drawing,
  color,
  onDraw,
}: {
  items: Annotation[];
  aspect: number;
  drawing: boolean;
  color: string;
  onDraw: (shape: Shape) => void;
}) {
  const [stroke, setStroke] = useState<[number, number][] | null>(null);
  const svg = useRef<SVGSVGElement>(null);
  const w = VIEW;
  const h = VIEW / aspect;

  const at = (e: PointerEvent<SVGSVGElement>): [number, number] => {
    const box = svg.current!.getBoundingClientRect();
    return [
      clamp01((e.clientX - box.left) / box.width),
      clamp01((e.clientY - box.top) / box.height),
    ];
  };

  const down = (e: PointerEvent<SVGSVGElement>) => {
    if (!drawing) return;
    e.currentTarget.setPointerCapture(e.pointerId);
    setStroke([at(e)]);
  };
  const move = (e: PointerEvent<SVGSVGElement>) => {
    if (!drawing || !stroke) return;
    setStroke([...stroke, at(e)]);
  };
  const up = () => {
    if (!stroke) return;
    const points = simplify(stroke);
    setStroke(null);
    if (points.length >= 2) onDraw({ type: "freehand", color, points });
  };

  const shapes: { key: string; shape: Shape; note?: string }[] = items.map((a) => ({
    key: a.id,
    shape: a.shape,
    note: a.note,
  }));
  if (stroke && stroke.length > 1)
    shapes.push({ key: "drawing", shape: { type: "freehand", color, points: stroke } });

  return (
    <svg
      ref={svg}
      className={`${styles.overlay} ${drawing ? styles.drawing : ""}`}
      viewBox={`0 0 ${w} ${h}`}
      preserveAspectRatio="none"
      aria-hidden="true"
      onPointerDown={down}
      onPointerMove={move}
      onPointerUp={up}
      onPointerCancel={up}
    >
      {shapes.map(({ key, shape, note }) => {
        const stroke = shape.color ?? "#e5483b";
        const place = notePlace(shape);
        return (
          <g key={key}>
            <path
              d={shapePath(shape, w, h)}
              fill="none"
              stroke={stroke}
              strokeWidth={5}
              strokeLinecap="round"
              strokeLinejoin="round"
              vectorEffect="non-scaling-stroke"
            />
            {note ? (
              <text
                x={place.centered ? place.x * w : place.x * w - 120}
                y={place.centered ? place.y * h + 31 : place.y * h - 8}
                textAnchor={place.centered ? "middle" : undefined}
                fill={stroke}
                className={styles.note}
              >
                {note}
              </text>
            ) : null}
          </g>
        );
      })}
    </svg>
  );
}
