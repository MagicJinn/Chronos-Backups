import path from "node:path";
import { fileURLToPath } from "node:url";
import { getModPageDescription } from "./create-mod-page-description.js";
import {
  curseforgeDescriptionProjectIds,
  syncCurseForgeProjectDescriptions,
} from "./curseforge-description.js";
import { resolveModrinthProjectId, updateModrinthProjectBody } from "./modrinth.js";
import { defaultPublishConfigPath, loadPublishPlatformConfig } from "./publish-config.js";

function envFlag(name: string, defaultValue = false): boolean {
  const value = process.env[name]?.trim().toLowerCase();
  if (!value) {
    return defaultValue;
  }
  return value === "1" || value === "true" || value === "yes";
}

function optionalEnv(name: string): string | undefined {
  const value = process.env[name]?.trim();
  return value || undefined;
}

export async function updateModPageDescription(): Promise<void> {
  const scriptDir = path.dirname(fileURLToPath(import.meta.url));
  const defaultRepoRoot = path.resolve(scriptDir, "..", "..", "..");
  const configPath = process.env.CHRONOS_PUBLISH_CONFIG?.trim() || defaultPublishConfigPath(scriptDir);
  const repoRoot = path.resolve(process.env.CHRONOS_REPO_ROOT?.trim() || defaultRepoRoot);
  const dryRun = envFlag("CHRONOS_PUBLISH_DRY_RUN");
  const skipModrinth = envFlag("CHRONOS_PUBLISH_SKIP_MODRINTH");
  const skipCurseforge = envFlag("CHRONOS_PUBLISH_SKIP_CURSEFORGE");
  const curseforgePreview = envFlag("CHRONOS_PUBLISH_CURSEFORGE_PREVIEW");
  const modrinthToken = optionalEnv("MODRINTH_TOKEN");
  const curseforgeToken = optionalEnv("CURSEFORGE_TOKEN");

  if (!dryRun && !skipModrinth && !modrinthToken) {
    throw new Error("MODRINTH_TOKEN is required unless CHRONOS_PUBLISH_SKIP_MODRINTH or CHRONOS_PUBLISH_DRY_RUN is set");
  }
  if (!dryRun && !skipCurseforge && !curseforgeToken) {
    throw new Error(
      "CURSEFORGE_TOKEN is required unless CHRONOS_PUBLISH_SKIP_CURSEFORGE or CHRONOS_PUBLISH_DRY_RUN is set",
    );
  }
  if (curseforgePreview && !curseforgeToken) {
    throw new Error("CURSEFORGE_TOKEN is required when CHRONOS_PUBLISH_CURSEFORGE_PREVIEW is set");
  }

  const platform = await loadPublishPlatformConfig(configPath);
  const modrinthProject =
    process.env.MODRINTH_PROJECT?.trim() || platform.modrinth.project;
  const body = await getModPageDescription(repoRoot);

  if (!skipModrinth) {
    const projectId = await resolveModrinthProjectId(
      modrinthProject,
      platform.userAgent,
      modrinthToken,
      dryRun,
    );

    await updateModrinthProjectBody(
      modrinthToken ?? "",
      projectId,
      body,
      platform.userAgent,
      dryRun,
    );

    const banner = "=".repeat(72);
    console.log(`\n${banner}`);
    console.log(`Modrinth project page updated (${body.length} chars)`);
    console.log(banner);
    console.log(body);
    console.log(`${banner}\n`);
  }

  if (!skipCurseforge) {
    await syncCurseForgeProjectDescriptions({
      token: curseforgeToken ?? "",
      projectIds: curseforgeDescriptionProjectIds(platform),
      markdown: body,
      userAgent: platform.userAgent,
      dryRun,
      preview: curseforgePreview,
    });
  }
}

async function main(): Promise<void> {
  await updateModPageDescription();
}

const invokedDirectly = process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url);

if (invokedDirectly) {
  main().catch((error: unknown) => {
    console.error(error instanceof Error ? error.message : error);
    process.exitCode = 1;
  });
}
