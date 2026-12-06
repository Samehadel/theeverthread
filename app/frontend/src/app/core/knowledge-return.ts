const returnKey = 'theeverthread-knowledge-return';
const reviewPath =
  /^\/knowledge\/chat-review\/[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/;
const workspaceTicketPath = /^\/knowledge\/tickets\/[1-9]\d*\?workspace=[1-9]\d*$/;

export function rememberKnowledgeReturn(url: string) {
  if (reviewPath.test(url) || workspaceTicketPath.test(url))
    sessionStorage.setItem(returnKey, url);
}

export function knowledgeReturn() {
  const url = sessionStorage.getItem(returnKey);
  return url && (reviewPath.test(url) || workspaceTicketPath.test(url))
    ? url
    : null;
}

export function clearKnowledgeReturn(url: string) {
  if (knowledgeReturn() === url) sessionStorage.removeItem(returnKey);
}
