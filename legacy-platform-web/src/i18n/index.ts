import italian from './messages_it.json'
import english from './messages_en.json'

export type Language = 'it' | 'en'

const catalogs = { it: italian, en: english } as const
const keys = Object.keys(italian) as Array<keyof typeof italian>

export function translateDocument(root: ParentNode, language: Language) {
  const byValue = new Map<string, string>()
  for (const key of keys) {
    byValue.set(italian[key], english[key])
    byValue.set(english[key], italian[key])
  }
  const translate = (value: string) => {
    const normalizedValue = value.replace(/\s+/g, ' ')
    const direct = byValue.get(normalizedValue)
    if (direct && direct !== value) return catalogs[language][
      keys.find((key) =>
        italian[key] === normalizedValue || english[key] === normalizedValue)!
    ]
    let translated = normalizedValue
    for (const key of [...keys].sort((left, right) =>
      Math.max(italian[right].length, english[right].length)
      - Math.max(italian[left].length, english[left].length))) {
      const current = language === 'it' ? english[key] : italian[key]
      const target = catalogs[language][key]
      if (translated.includes(current)) {
        translated = translated.split(current).join(target)
      }
    }
    return translated
  }

  const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT)
  const textNodes: Text[] = []
  while (walker.nextNode()) textNodes.push(walker.currentNode as Text)
  textNodes.forEach((node) => {
    if (!node.data.trim()) return
    const leading = node.data.match(/^\s*/)?.[0] ?? ''
    const trailing = node.data.match(/\s*$/)?.[0] ?? ''
    const value = node.data.trim()
    const translated = translate(value)
    if (translated !== value) node.data = leading + translated + trailing
  })

  root.querySelectorAll<HTMLElement>('[placeholder], [title], [aria-label], [data-tooltip]')
    .forEach((element) => {
      for (const attribute of ['placeholder', 'title', 'aria-label', 'data-tooltip']) {
        const value = element.getAttribute(attribute)
        if (value) {
          const translated = translate(value)
          if (translated !== value) element.setAttribute(attribute, translated)
        }
      }
    })
}
