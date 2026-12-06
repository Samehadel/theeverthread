import { InvitationLink } from './acceptance.api';

const key = 'theeverthread.invitation-return';
const lifetime = 30 * 60 * 1000;

export function saveInvitationReturn(link: InvitationLink) {
  sessionStorage.setItem(key, Date.now() + ' ' + link.id + '.' + link.token);
}

export function takeInvitationReturn(): string | null {
  const stored = sessionStorage.getItem(key);
  sessionStorage.removeItem(key);
  const match = /^(\d+) ([1-9][0-9]{0,18}\.[A-Za-z0-9_-]{43})$/.exec(stored ?? '');
  if (!match || Date.now() - Number(match[1]) > lifetime) return null;
  return '/invitation/accept#' + match[2];
}
