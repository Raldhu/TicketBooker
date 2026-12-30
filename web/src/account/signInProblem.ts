import type { ServerInfo } from '../api/types'

/** Why the server doesn't accept a sign-in, for whoever set the two up. [project]: the site's Firebase project. */
export function signInProblem(project: string | undefined, server: ServerInfo | undefined): string {
  if (!project) return 'This server asks for sign-in, but this site has no Firebase settings. web/README.md explains both ways to run it.'
  if (!server) return 'The server didn’t accept your sign-in.'
  if (server.firebaseProject === project) return 'The server didn’t accept your sign-in. Sign out, then sign in again.'
  if (server.firebaseProject) return `This site signs you in with the Firebase project ${project}, but the server only accepts ${server.firebaseProject}. Both need the same one.`
  return 'The booking server was started without sign-in, so it can’t accept yours. Restart it: scripts/stop-server.sh, then scripts/start-server.sh.'
}
