// @vitest-environment jsdom
import { render, screen } from "@testing-library/react";
import { expect, it } from "vitest";
import { Badge } from "./ui";
it("includes a readable state alongside the icon", () => {
  render(<Badge status="NEEDS_REVIEW" />);
  expect(screen.getByText("Needs Review")).toBeTruthy();
});
