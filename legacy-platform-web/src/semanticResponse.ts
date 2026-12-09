type SemanticSection = {
  title: string
  items: string[]
}

const sectionAliases: Array<[RegExp, string]> = [
  [/^(purpose|scope|scopo|intent|intent.*)$/i, 'Purpose'],
  [/^(business rules?|rules?|regole.*)$/i, 'Business Rules'],
  [/^(validations?|validazioni)$/i, 'Validations'],
  [/^(authorization|authorizations?|autorizzazioni|security)$/i, 'Authorizations'],
  [/^(formulas?|calculations?|calcoli.*)$/i, 'Calculations and Formulas'],
  [/^(outcome|result|results?|esito)$/i, 'Outcome'],
  [/^(evidence|evidenze.*|sources?|citations?)$/i, 'Source Evidence'],
  [/^(limitations?|limits?|assumptions?|unknowns?|limiti.*)$/i, 'Limitations and Unverified Points']
]

function normalizeTitle(value: string) {
  const clean = value.trim()
    .replace(/([a-z0-9])([A-Z])/g, '$1 $2')
    .replace(/[_-]+/g, ' ')
  return sectionAliases.find(([pattern]) => pattern.test(clean))?.[1]
    ?? clean.replace(/\b\w/g, (letter) => letter.toUpperCase())
}

function scalarItems(value: unknown): string[] {
  if (value == null || value === '') return []
  if (Array.isArray(value)) return value.flatMap(scalarItems)
  if (typeof value === 'object') {
    return Object.entries(value as Record<string, unknown>)
      .flatMap(([key, item]) =>
        item == null || item === ''
          ? []
          : [`${normalizeTitle(key)}: ${scalarItems(item).join('; ')}`])
  }
  return String(value).split(/\n+/).map((item) => item.trim()).filter(Boolean)
}

function jsonSections(response: string): SemanticSection[] | null {
  try {
    const parsed = JSON.parse(response) as unknown
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) return null
    return Object.entries(parsed as Record<string, unknown>)
      .map(([title, value]) => ({
        title: normalizeTitle(title),
        items: scalarItems(value)
      }))
      .filter((section) => section.items.length > 0)
  } catch {
    return null
  }
}

function textSections(response: string): SemanticSection[] {
  const sections: SemanticSection[] = []
  const lines = response
    .replace(/^```(?:json|markdown)?\s*/i, '')
    .replace(/\s*```$/, '')
    .replace(/\r/g, '')
    .split('\n')
  let current = 'Analysis'

  const append = (item: string) => {
    const value = item.trim().replace(/^[-*•]\s*/, '')
    if (!value) return
    let section = sections.find((entry) => entry.title === current)
    if (!section) {
      section = { title: current, items: [] }
      sections.push(section)
    }
    section.items.push(value)
  }

  for (const line of lines) {
    const heading = line.trim().match(/^#{1,4}\s+(.+)$/)
      ?? line.trim().match(/^\*\*(.+?)\*\*:?\s*$/)
      ?? line.trim().match(/^([A-Za-zÀ-ÿ][^:]{2,45}):\s*$/)
    if (heading) {
      current = normalizeTitle(heading[1])
      continue
    }
    const inlineHeading = line.trim().match(
      /^([A-Za-zÀ-ÿ][^:]{2,45}):\s+(.+)$/)
    if (inlineHeading) {
      current = normalizeTitle(inlineHeading[1])
      append(inlineHeading[2])
    } else {
      append(line)
    }
  }
  return sections.filter((section) => section.items.length > 0)
}

export function formatSemanticResponse(response: string): SemanticSection[] {
  const cleaned = response
    .trim()
    .replace(/^```(?:json|markdown)?\s*/i, '')
    .replace(/\s*```$/, '')
  if (!cleaned) return [{ title: 'Analysis', items: ['No response available.'] }]
  return jsonSections(cleaned) ?? textSections(cleaned)
}
