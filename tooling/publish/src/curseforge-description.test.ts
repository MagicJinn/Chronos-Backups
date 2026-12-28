import assert from "node:assert/strict";
import test from "node:test";
import {
  convertMarkdownToCurseForgeHtml,
  CURSEFORGE_DESCRIPTION_TYPE_HTML,
  CURSEFORGE_DESCRIPTION_TYPE_MARKDOWN,
  resolveCurseForgeDescriptionPayload,
} from "./curseforge-description.js";

test("resolveCurseForgeDescriptionPayload converts markdown to HTML when HTML is supported", () => {
  const payload = resolveCurseForgeDescriptionPayload("# Title\n\n**bold**", [CURSEFORGE_DESCRIPTION_TYPE_HTML]);
  assert.equal(payload.descriptionType, CURSEFORGE_DESCRIPTION_TYPE_HTML);
  assert.match(payload.description, /<h1[^>]*>Title<\/h1>/);
  assert.match(payload.description, /<strong>bold<\/strong>/);
});

test("resolveCurseForgeDescriptionPayload keeps markdown when only markdown is supported", () => {
  const markdown = "## Section\n\n- one";
  const payload = resolveCurseForgeDescriptionPayload(markdown, [CURSEFORGE_DESCRIPTION_TYPE_MARKDOWN]);
  assert.equal(payload.descriptionType, CURSEFORGE_DESCRIPTION_TYPE_MARKDOWN);
  assert.equal(payload.description, markdown);
});

test("resolveCurseForgeDescriptionPayload prefers HTML when both types are listed", () => {
  const payload = resolveCurseForgeDescriptionPayload("text", [
    CURSEFORGE_DESCRIPTION_TYPE_MARKDOWN,
    CURSEFORGE_DESCRIPTION_TYPE_HTML,
  ]);
  assert.equal(payload.descriptionType, CURSEFORGE_DESCRIPTION_TYPE_HTML);
  assert.match(payload.description, /<p>text<\/p>/);
});

test("convertMarkdownToCurseForgeHtml renders links for badges", () => {
  const html = convertMarkdownToCurseForgeHtml(
    '[![Modrinth](https://img.shields.io/badge/Modrinth-x)](https://modrinth.com/mod/chronos-backups)',
  );
  assert.match(html, /<a[^>]+href="https:\/\/modrinth\.com\/mod\/chronos-backups"/);
  assert.match(html, /<img[^>]+src="https:\/\/img\.shields\.io/);
});