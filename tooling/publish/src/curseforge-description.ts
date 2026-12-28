import showdown from "showdown";
import type { PublishPlatformConfig } from "./publish-config.js";

/**
 * CurseForge Authors Console API (https://authors.curseforge.com/_api).
 * Used for project page descriptions; not documented on the legacy Upload API
 * (https://minecraft.curseforge.com/api). Same {@link CURSEFORGE_TOKEN} / X-Api-Token
 * header as jar uploads. If this surface changes, description sync fails loudly and
 * does not affect file uploads.
 *
 * @see https://www.npmjs.com/package/@curseforge/authors-console-mcp
 */
export const CURSEFORGE_AUTHORS_CONSOLE_API = "https://authors.curseforge.com/_api";

export const CURSEFORGE_DESCRIPTION_TYPE_HTML = 1;
export const CURSEFORGE_DESCRIPTION_TYPE_MARKDOWN = 5;

const SUPPORTED_HTML_TAGS_URL =
  "https://support.curseforge.com/support/solutions/articles/9000284625-supported-html-tags-css-for-project-descriptions";

export interface CurseForgeAuthorsProject {
  id: number;
  supportedDescriptionTypes?: number[];
}

export interface CurseForgeDescriptionPayload {
  description: string;
  descriptionType: number;
}

let markdownConverter: showdown.Converter | undefined;

/** Markdown conversion aligned with @curseforge/authors-console-mcp core Showdown options. */
export function convertMarkdownToCurseForgeHtml(markdown: string): string {
  if (!markdownConverter) {
    markdownConverter = new showdown.Converter();
    markdownConverter.setFlavor("github");
    markdownConverter.setOption("strikethrough", true);
    markdownConverter.setOption("simpleLineBreaks", false);
    markdownConverter.setOption("openLinksInNewWindow", true);
    markdownConverter.setOption("backslashEscapesHTMLTags", true);
  }
  return markdownConverter.makeHtml(markdown);
}

/**
 * Mirrors resolveDescription() in @curseforge/authors-console-mcp: prefer HTML after
 * Markdown conversion when the project supports HTML.
 */
export function resolveCurseForgeDescriptionPayload(
  markdown: string,
  supportedTypes: number[],
): CurseForgeDescriptionPayload {
  const supportsHtml = supportedTypes.includes(CURSEFORGE_DESCRIPTION_TYPE_HTML);
  if (supportsHtml) {
    return {
      description: convertMarkdownToCurseForgeHtml(markdown),
      descriptionType: CURSEFORGE_DESCRIPTION_TYPE_HTML,
    };
  }
  if (supportedTypes.includes(CURSEFORGE_DESCRIPTION_TYPE_MARKDOWN)) {
    return { description: markdown, descriptionType: CURSEFORGE_DESCRIPTION_TYPE_MARKDOWN };
  }
  throw new Error(
    `CurseForge project does not support HTML or Markdown descriptions (supported types: ${supportedTypes.join(", ")}). ` +
      "Description sync uses the Authors Console API; check supportedDescriptionTypes on GET /projects/{id}.",
  );
}

function authorsConsoleHeaders(token: string, userAgent: string): Record<string, string> {
  return {
    "X-Api-Token": token,
    Accept: "application/json",
    "User-Agent": userAgent,
  };
}

async function readAuthorsConsoleError(response: Response): Promise<string> {
  const text = await response.text();
  try {
    const data = JSON.parse(text) as { message?: string | string[] };
    if (Array.isArray(data.message)) {
      return data.message.join("; ");
    }
    if (typeof data.message === "string" && data.message) {
      return data.message;
    }
  } catch {
    // fall through
  }
  return text || response.statusText;
}

export async function fetchCurseForgeAuthorsProject(
  token: string,
  projectId: string,
  userAgent: string,
): Promise<CurseForgeAuthorsProject> {
  const response = await fetch(`${CURSEFORGE_AUTHORS_CONSOLE_API}/projects/${encodeURIComponent(projectId)}`, {
    headers: authorsConsoleHeaders(token, userAgent),
  });
  if (!response.ok) {
    const message = await readAuthorsConsoleError(response);
    throw new Error(
      `CurseForge Authors Console GET /projects/${projectId} failed (${response.status}): ${message}. ` +
        "Description sync is separate from jar uploads; verify CURSEFORGE_TOKEN and the Authors Console API.",
    );
  }
  return (await response.json()) as CurseForgeAuthorsProject;
}

export async function previewCurseForgeProjectDescription(
  token: string,
  description: string,
  descriptionType: number,
  userAgent: string,
): Promise<string> {
  const response = await fetch(`${CURSEFORGE_AUTHORS_CONSOLE_API}/projects/description/preview`, {
    method: "POST",
    headers: {
      ...authorsConsoleHeaders(token, userAgent),
      "Content-Type": "application/json",
    },
    body: JSON.stringify({ description, descriptionType }),
  });
  if (!response.ok) {
    const message = await readAuthorsConsoleError(response);
    throw new Error(
      `CurseForge Authors Console POST /projects/description/preview failed (${response.status}): ${message}. ` +
        `Sanitized HTML must use supported tags (${SUPPORTED_HTML_TAGS_URL}).`,
    );
  }
  const data = (await response.json()) as { Description?: string };
  return data.Description ?? description;
}

async function putCurseForgeProjectDescription(
  token: string,
  projectId: string,
  payload: CurseForgeDescriptionPayload,
  userAgent: string,
): Promise<CurseForgeDescriptionPayload> {
  const response = await fetch(
    `${CURSEFORGE_AUTHORS_CONSOLE_API}/projects/description/${encodeURIComponent(projectId)}`,
    {
      method: "PUT",
      headers: {
        ...authorsConsoleHeaders(token, userAgent),
        "Content-Type": "application/json",
      },
      body: JSON.stringify({
        description: payload.description,
        descriptionType: payload.descriptionType,
      }),
    },
  );
  if (!response.ok) {
    const message = await readAuthorsConsoleError(response);
    throw new Error(
      `CurseForge Authors Console PUT /projects/description/${projectId} failed (${response.status}): ${message}. ` +
        "Jar uploads use a different API; fix or disable description sync without blocking releases.",
    );
  }
  const saved = (await response.json()) as { Description?: string; DescriptionType?: number };
  return {
    description: saved.Description ?? payload.description,
    descriptionType: saved.DescriptionType ?? payload.descriptionType,
  };
}

export function curseforgeDescriptionProjectIds(platform: PublishPlatformConfig): string[] {
  return [platform.curseforge.modsProjectId, platform.curseforge.pluginsProjectId];
}

export async function syncCurseForgeProjectDescriptions(options: {
  token: string;
  projectIds: string[];
  markdown: string;
  userAgent: string;
  dryRun: boolean;
  preview: boolean;
}): Promise<void> {
  const { token, projectIds, markdown, userAgent, dryRun, preview } = options;

  if (!markdown.trim()) {
    throw new Error("Mod page description is empty; refusing to update CurseForge projects.");
  }

  for (const projectId of projectIds) {
    const project = dryRun && !preview
      ? null
      : await fetchCurseForgeAuthorsProject(token, projectId, userAgent);

    const supportedTypes =
      project?.supportedDescriptionTypes?.length ? project.supportedDescriptionTypes : [CURSEFORGE_DESCRIPTION_TYPE_HTML];
    const payload = resolveCurseForgeDescriptionPayload(markdown, supportedTypes);

    if (dryRun) {
      console.log(
        `[dry-run] CurseForge project ${projectId}: descriptionType=${payload.descriptionType}, ${payload.description.length} chars`,
      );
      if (preview && payload.descriptionType === CURSEFORGE_DESCRIPTION_TYPE_HTML) {
        const sanitized = await previewCurseForgeProjectDescription(
          token,
          payload.description,
          CURSEFORGE_DESCRIPTION_TYPE_HTML,
          userAgent,
        );
        console.log(`[dry-run] CurseForge project ${projectId} preview (${sanitized.length} chars sanitized HTML)`);
      }
      continue;
    }

    await putCurseForgeProjectDescription(token, projectId, payload, userAgent);
    console.log(
      `CurseForge project ${projectId} description updated (type ${payload.descriptionType}, ${payload.description.length} chars)`,
    );
  }
}