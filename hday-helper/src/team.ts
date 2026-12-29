/** Team configuration files. */

import { existsSync, readFileSync, statSync } from "fs";
import { toLine } from "../../frontend/src/lib/hday/serializer";
import type { HdayEvent } from "../../frontend/src/lib/hday/types";
import { TeamNotFoundError, checkShareAccessible, getConfigDir, getTeamFilePath } from "./files";

// ---------------------------------------------------------------------------
// Serialization helpers
// ---------------------------------------------------------------------------

export function eventsToText(events: HdayEvent[]): string {
  return events.map((e) => toLine(e)).join("\n") + "\n";
}

// ---------------------------------------------------------------------------
// Team types
// ---------------------------------------------------------------------------

export interface TeamMember {
  username: string;
  display_name: string;
}

export interface TeamSection {
  title: string | null;
  members: TeamMember[];
}

export interface TeamMemberHdayData {
  username: string;
  display_name: string;
  raw: string;
  events: HdayEvent[];
  etag: string | null;
}

export interface TeamSectionHdayData {
  title: string | null;
  members: TeamMemberHdayData[];
}

// ---------------------------------------------------------------------------
// Team file parsers
// ---------------------------------------------------------------------------

export function parseTeamConfig(teamId: string): string {
  checkShareAccessible();

  const configDir = getConfigDir();
  if (!existsSync(configDir) || !statSync(configDir).isDirectory()) {
    throw new TeamNotFoundError("Config directory not found");
  }

  const configPath = getTeamFilePath(teamId, "conf");
  if (!existsSync(configPath)) {
    throw new TeamNotFoundError("Team configuration not found");
  }

  const content = readFileSync(configPath, "utf-8");
  for (const line of content.split("\n")) {
    const trimmed = line.trim();
    if (!trimmed || !trimmed.includes("=")) continue;
    const eqIdx = trimmed.indexOf("=");
    const key = trimmed.slice(0, eqIdx).trim();
    const value = trimmed.slice(eqIdx + 1).trim();
    if (key === "groupname" && value) return value;
  }

  throw new TeamNotFoundError("groupname field not found in config file");
}

export interface ParsedPeople {
  sections: TeamSection[];
  members: TeamMember[];
}

export function parsePeopleFile(teamId: string): ParsedPeople {
  checkShareAccessible();

  const peoplePath = getTeamFilePath(teamId, "people");
  if (!existsSync(peoplePath)) {
    throw new TeamNotFoundError("Team members file not found");
  }

  const content = readFileSync(peoplePath, "utf-8");
  const sections: TeamSection[] = [];
  const allMembers: TeamMember[] = [];
  let currentTitle: string | null = null;
  let currentMembers: TeamMember[] = [];

  for (const rawLine of content.split("\n")) {
    const line = rawLine.trim();
    if (!line) continue;

    const headingMatch = line.match(/^<h([1-6])\b[^>]*>(.*)<\/h\1>\s*$/i);
    if (headingMatch) {
      if (currentMembers.length > 0) {
        sections.push({ title: currentTitle, members: currentMembers });
        currentMembers = [];
      }
      currentTitle = headingMatch[2].trim();
      continue;
    }

    if (!line.includes(",")) continue;
    const commaIdx = line.indexOf(",");
    const username = line.slice(0, commaIdx).trim();
    const displayName = line.slice(commaIdx + 1).trim();
    if (username) {
      const member: TeamMember = { username, display_name: displayName };
      currentMembers.push(member);
      allMembers.push(member);
    }
  }

  if (currentMembers.length > 0) {
    sections.push({ title: currentTitle, members: currentMembers });
  }
  if (sections.length === 0 && allMembers.length > 0) {
    sections.push({ title: null, members: allMembers });
  }

  return { sections, members: allMembers };
}
