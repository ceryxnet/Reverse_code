import { FormEvent, useEffect, useMemo, useRef, useState } from 'react'
import { version as appVersion } from '../package.json'
import { formatSemanticResponse } from './semanticResponse'
import {
  translateDocument,
  type Language
} from './i18n'
import {
  Background,
  Controls,
  MiniMap,
  ReactFlow,
  type Edge,
  type Node
} from '@xyflow/react'

type View =
  | 'dashboard'
  | 'source'
  | 'graph'
  | 'flows'
  | 'rules'
  | 'db2'
  | 'ejb'
  | 'analysis'
  | 'semantic'
  | 'ddd'
  | 'documentation'
  | 'chat'

type Fact = {
  kind?: string
  sourceFile?: string
  name?: string
  table?: string
  physicalObject?: string
  operation?: string
  sqlText?: string
  strutsAction?: string
  actionType?: string
  presentationType?: string
  servletName?: string
  servletClass?: string
  urlPatterns?: string[]
  lifecycleMethods?: string[]
  repository?: string
  entryType?: string
  entryName?: string
  entryClass?: string
  objectFunction?: string
  objectName?: string
  functionCode?: string
  resolutionKind?: string
  resolutionKey?: string
  declaringType?: string
  declaringMethod?: string
  line?: number
  callPath?: string[]
  ejbBean?: string
  springBean?: string
  daoMethod?: string
  transactionInfo?: string
  conceptKind?: string
  functionalArea?: string
  description?: string
  evidenceRefs?: string[]
  artifact?: string
  raw?: string
}

type PipelineStats = {
  jsonlFiles: number
  facts: Record<string, number>
}

type RagCitation = {
  sourceFile?: string
  javaType?: string
  javaMethod?: string
  line?: number
  db2Object?: string
  businessRuleId?: string
  artifact?: string
}

type RagResponse = {
  answer: string
  citations: RagCitation[]
  matchedFacts: string[]
  score: number
  total: number
  offset: number
  limit: number
}

const navigation: Array<{ id: View; label: string }> = [
  { id: 'dashboard', label: 'Executive Dashboard' },
  { id: 'source', label: 'Source Explorer' },
  { id: 'graph', label: 'Knowledge Graph' },
  { id: 'flows', label: 'E2E Flow Viewer' },
  { id: 'rules', label: 'Business Rules' },
  { id: 'db2', label: 'DB2 Lineage' },
  { id: 'ejb', label: 'EJB Catalog' },
  { id: 'analysis', label: 'Pipeline Runner' },
  { id: 'semantic', label: 'Semantic AI Output' },
  { id: 'ddd', label: 'Modernization & DDD' },
  { id: 'documentation', label: 'Documentation' },
  { id: 'chat', label: 'RAG Chat' }
]

async function getJson<T>(url: string): Promise<T> {
  const response = await fetch(url)
  if (!response.ok) throw new Error(`Request failed: ${response.status}`)
  return response.json() as Promise<T>
}

function TooltipLabel({ text, description }: {
  text: string
  description: string
}) {
  return (
    <span
      className="tooltip-label"
      tabIndex={0}
      data-tooltip={description}
      aria-label={`${text}: ${description}`}
    >
      {text}
      <span className="tooltip-icon" aria-hidden="true">?</span>
    </span>
  )
}

function App() {
  const [language, setLanguage] = useState<Language>(
    () => sessionStorage.getItem('reverse-code.language') === 'en' ? 'en' : 'it'
  )
  const [view, setView] = useState<View>('dashboard')
  const [visitedViews, setVisitedViews] = useState<Set<View>>(
    () => new Set(['dashboard'])
  )
  const [facts, setFacts] = useState<Fact[]>([])
  const [stats, setStats] = useState<PipelineStats | null>(null)
  const [error, setError] = useState('')
  const [statsError, setStatsError] = useState('')
  const [repositories, setRepositories] = useState<RepositoryOption[]>([])
  const [selectedRepository, setSelectedRepository] = useState(
    () => sessionStorage.getItem('reverse-code.selected-repository') ?? ''
  )

  const repositoryOption = repositories.find(
    (item) => item.sourcePath === selectedRepository
  )
  const repositoryName = repositoryOption?.name ?? ''

  useEffect(() => {
    sessionStorage.setItem('reverse-code.language', language)
    document.documentElement.lang = language
    const root = document.querySelector('.app-shell')
    if (!root) return
    translateDocument(root, language)
    let timer: number | undefined
    const observer = new MutationObserver(() => {
      if (timer) window.clearTimeout(timer)
      timer = window.setTimeout(() => {
        observer.disconnect()
        translateDocument(root, language)
        observer.observe(root, {
          subtree: true,
          childList: true
        })
      }, 75)
    })
    observer.observe(root, {
      subtree: true,
      childList: true
    })
    return () => {
      if (timer) window.clearTimeout(timer)
      observer.disconnect()
    }
  }, [language, view, visitedViews, repositories, selectedRepository])

  useEffect(() => {
    let disposed = false
    const loadRepositories = () =>
      getJson<{ repositories: RepositoryOption[] }>('/api/pipelines/repositories')
      .then((result) => {
        if (disposed) return
        setRepositories(result.repositories)
        setSelectedRepository((current) =>
          result.repositories.some((item) => item.sourcePath === current)
            ? current
            : result.repositories[0]?.sourcePath ?? ''
        )
      })
      .catch((caught: unknown) => {
        if (!disposed) setError(
          caught instanceof Error
            ? caught.message
            : 'Impossibile caricare i repository'
        )
      })
    void loadRepositories()
    const timer = window.setInterval(() => void loadRepositories(), 15_000)
    return () => {
      disposed = true
      window.clearInterval(timer)
    }
  }, [])

  useEffect(() => {
    if (selectedRepository) {
      sessionStorage.setItem(
        'reverse-code.selected-repository',
        selectedRepository
      )
    } else {
      sessionStorage.removeItem('reverse-code.selected-repository')
    }
  }, [selectedRepository])

  function navigateTo(nextView: View) {
    setVisitedViews((current) => new Set(current).add(nextView))
    setView(nextView)
  }

  useEffect(() => {
    if (view !== 'dashboard') return
    let disposed = false
    setError('')
    setStatsError('')
    setStats(null)
    const repositoryQuery = new URLSearchParams({
      limit: '500',
      repository: repositoryName
    })
    getJson<Fact[]>(`/api/pipeline/facts?${repositoryQuery}`).then((pipelineFacts) => {
      if (!disposed) setFacts(pipelineFacts)
    }).catch((caught: unknown) => {
      if (!disposed) setError(caught instanceof Error ? caught.message : 'Unable to load pipeline facts')
    })
    getJson<PipelineStats>(
      `/api/pipeline/stats?repository=${encodeURIComponent(repositoryName)}`
    ).then((pipelineStats) => {
      if (!disposed) setStats(pipelineStats)
    }).catch((caught: unknown) => {
      if (!disposed) setStatsError(caught instanceof Error ? caught.message : 'Unable to load pipeline statistics')
    })
    return () => { disposed = true }
  }, [view, repositoryName])

  return (
    <div className="app-shell">
      <aside className="sidebar">
        <div className="brand">
          <div className="brand-mark">LD</div>
          <div>
            <strong>Legacy Discovery</strong>
            <span>Enterprise Knowledge Platform</span>
          </div>
        </div>
        <nav>
          {navigation.map((item) => (
            <button
              className={view === item.id ? 'nav-item active' : 'nav-item'}
              key={item.id}
              onClick={() => navigateTo(item.id)}
            >
              {item.label}
            </button>
          ))}
        </nav>
      </aside>

      <main className="main">
        <header className="topbar">
          <div>
            <p className="eyebrow">NODE 1 / CORE & DATA</p>
            <h1>{navigation.find((item) => item.id === view)?.label}</h1>
          </div>
          <div className="topbar-info">
            {view === 'dashboard' && (
              <span className="app-version">Versione {appVersion}</span>
            )}
            <div className="status"><span /> Pipeline offline ready</div>
            <select
              className="global-language-select"
              aria-label="Lingua interfaccia"
              value={language}
              onChange={(event) => setLanguage(event.target.value as Language)}
            >
              <option value="it">Italiano</option>
              <option value="en">English</option>
            </select>
            <select
              className="global-repository-select"
              aria-label="Repository attivo"
              value={selectedRepository}
              onChange={(event) => setSelectedRepository(event.target.value)}
            >
              <option value="">Seleziona repository</option>
              {repositories.map((item) => (
                <option key={item.name} value={item.sourcePath}>
                  {item.name}
                </option>
              ))}
            </select>
          </div>
        </header>

        {error && <div className="error-banner">{error}</div>}

        <div hidden={view !== 'dashboard'}>
          <Dashboard facts={facts} stats={stats} statsError={statsError} />
        </div>
        {visitedViews.has('source') && <div hidden={view !== 'source'}>
          <SourceExplorer key={repositoryName} repository={repositoryName} />
        </div>}
        {visitedViews.has('graph') && <div hidden={view !== 'graph'}>
          <KnowledgeGraph key={repositoryName} repository={repositoryName} />
        </div>}
        {visitedViews.has('flows') && <div hidden={view !== 'flows'}>
          <FlowViewer key={repositoryName} repository={repositoryName} />
        </div>}
        {visitedViews.has('rules') && <div hidden={view !== 'rules'}>
          <BusinessRules key={repositoryName} repository={repositoryName} facts={facts} />
        </div>}
        {visitedViews.has('db2') && <div hidden={view !== 'db2'}>
          <Db2Lineage key={repositoryName} repository={repositoryName} facts={facts} />
        </div>}
        {visitedViews.has('ejb') && <div hidden={view !== 'ejb'}>
          <EjbCatalog key={repositoryName} repository={repositoryName} />
        </div>}
        {visitedViews.has('analysis') && <div hidden={view !== 'analysis'}>
          <PipelineRunner
            key={selectedRepository}
            repositories={repositories}
            repository={selectedRepository}
            onRepositoryChange={setSelectedRepository}
          />
        </div>}
        {visitedViews.has('semantic') && <div hidden={view !== 'semantic'}>
          <SemanticResults key={repositoryName} repository={repositoryName} />
        </div>}
        {visitedViews.has('ddd') && <div hidden={view !== 'ddd'}>
          <ModernizationView key={repositoryName} repository={repositoryName} />
        </div>}
        {visitedViews.has('documentation') && <div hidden={view !== 'documentation'}>
          <DocumentationView key={repositoryName} repository={repositoryName} />
        </div>}
        {visitedViews.has('chat') && <div hidden={view !== 'chat'}>
          <RagChat key={repositoryName} repository={repositoryName} />
        </div>}
      </main>
    </div>
  )
}

function Dashboard({ facts, stats, statsError }: {
  facts: Fact[]
  stats: PipelineStats | null
  statsError: string
}) {
  const allKinds = Object.entries(stats?.facts ?? {}).sort((a, b) => b[1] - a[1])
  const kinds = allKinds.slice(0, 8)
  const files = new Set(facts.map((fact) => fact.sourceFile).filter(Boolean)).size
  const pending = statsError ? 'Unavailable' : 'Loading…'
  return (
    <div className="content-grid">
      <section className="metric-grid">
        <Metric label="Indexed facts" value={stats ? allKinds.reduce((total, [, count]) => total + count, 0) : pending} accent="cyan" />
        <Metric label="Source evidence (first 500 facts)" value={files} accent="amber" />
        <Metric label="Fact types" value={stats ? allKinds.length : pending} accent="violet" />
        <Metric label="JSONL artifacts" value={stats?.jsonlFiles ?? pending} accent="green" />
      </section>

      <section className="panel wide">
        <div className="panel-header">
          <div><p className="eyebrow">PIPELINE COVERAGE</p><h2>Discovery inventory</h2></div>
        </div>
        <div className="bars">
          {kinds.map(([kind, count]) => (
            <div className="bar-row" key={kind}>
              <span>{kind.replaceAll('_', ' ')}</span>
              <div className="bar-track"><div style={{ width: `${Math.max(8, count / kinds[0][1] * 100)}%` }} /></div>
              <strong>{count}</strong>
            </div>
          ))}
          {statsError && <p className="empty">Unable to load statistics: {statsError}</p>}
          {!stats && !statsError && <p className="empty">Loading pipeline statistics…</p>}
          {stats && kinds.length === 0 && <p className="empty">No pipeline JSONL loaded.</p>}
        </div>
      </section>

      <section className="panel">
        <p className="eyebrow">LATEST EVIDENCE</p>
        <h2>Recent discoveries</h2>
        <div className="fact-list">
          {facts.slice(0, 8).map((fact, index) => (
            <div className="fact-row" key={`${fact.kind}-${index}`}>
              <span className="kind">{fact.kind ?? 'FACT'}</span>
              <div>
                <strong>{fact.name || fact.sourceFile || 'Unnamed evidence'}</strong>
                <small>{fact.sourceFile || fact.artifact}</small>
              </div>
            </div>
          ))}
        </div>
      </section>
    </div>
  )
}

function Metric({ label, value, accent }: {
  label: string
  value: number | string
  accent: string
}) {
  return (
    <article className={`metric ${accent}`}>
      <span>{label}</span>
      <strong>{value}</strong>
    </article>
  )
}

function FilteredTable({ facts, kind, title }: {
  facts: Fact[]
  kind: string
  title: string
}) {
  const filtered = facts.filter((fact) => fact.kind === kind)
  return (
    <section className="panel">
      <div className="panel-header"><div><p className="eyebrow">CATALOG</p><h2>{title}</h2></div></div>
      <div className="table-wrap">
        <table>
          <thead><tr><th>Name</th><th>Source</th><th>Artifact</th></tr></thead>
          <tbody>
            {filtered.map((fact, index) => (
              <tr key={`${fact.name}-${index}`}>
                <td>{fact.name || 'Unnamed'}</td>
                <td>{fact.sourceFile || '-'}</td>
                <td className="mono">{fact.artifact}</td>
              </tr>
            ))}
          </tbody>
        </table>
        {filtered.length === 0 && <p className="empty">No {kind.toLowerCase()} facts found.</p>}
      </div>
    </section>
  )
}

type SourceFileItem = {
  path: string
  type: string
  sizeBytes: number
  totalLines: number
  codeLines: number
  status: string
}

type SourceFilesPage = {
  total: number
  offset: number
  limit: number
  items: SourceFileItem[]
  types: Record<string, number>
}

type SourceContent = {
  path: string
  binary: boolean
  truncated: boolean
  content: string
  message?: string
}

function SourceExplorer({ repository }: { repository: string }) {
  const [search, setSearch] = useState('')
  const [type, setType] = useState('')
  const [page, setPage] = useState(0)
  const [data, setData] = useState<SourceFilesPage>({
    total: 0, offset: 0, limit: 100, items: [], types: {}
  })
  const [selected, setSelected] = useState<SourceFileItem | null>(null)
  const [content, setContent] = useState<SourceContent | null>(null)
  const [loading, setLoading] = useState(true)
  const [loadingContent, setLoadingContent] = useState(false)
  const [error, setError] = useState('')

  async function loadFiles(nextPage = page) {
    if (!repository) {
      setLoading(false)
      return
    }
    setLoading(true)
    setError('')
    const params = new URLSearchParams({
      query: search,
      type,
      repository,
      offset: String(nextPage * 100),
      limit: '100',
      t: Date.now().toString()
    })
    try {
      setData(await getJson<SourceFilesPage>(`/api/source/files?${params}`))
    } catch (caught) {
      setError(caught instanceof Error ? caught.message : 'Unable to load source files')
    } finally {
      setLoading(false)
    }
  }

  async function openFile(file: SourceFileItem) {
    setSelected(file)
    setContent(null)
    setLoadingContent(true)
    setError('')
    try {
      const params = new URLSearchParams({ repository, path: file.path })
      setContent(await getJson<SourceContent>(`/api/source/content?${params}`))
    } catch (caught) {
      setError(caught instanceof Error ? caught.message : 'Unable to load file content')
    } finally {
      setLoadingContent(false)
    }
  }

  useEffect(() => {
    if (!repository) return
    setPage(0)
    setSelected(null)
    setContent(null)
    void loadFiles(0)
  }, [repository])

  const pages = Math.max(1, Math.ceil(data.total / data.limit))
  return (
    <section className="panel source-explorer">
      <div className="panel-header source-header">
        <div>
          <p className="eyebrow">SOURCE INVENTORY</p>
          <h2>Repository File Explorer</h2>
        </div>
        <div className="source-filters">
          <span className="kind">{repository || 'Repository non selezionato'}</span>
          <input
            className="search"
            value={search}
            onChange={(event) => setSearch(event.target.value)}
            onKeyDown={(event) => {
              if (event.key === 'Enter') {
                setPage(0)
                void loadFiles(0)
              }
            }}
            placeholder="Cerca percorso file..."
          />
          <select value={type} onChange={(event) => {
            setType(event.target.value)
            setPage(0)
          }}>
            <option value="">Tutti i tipi</option>
            {Object.entries(data.types).map(([kind, count]) => (
              <option key={kind} value={kind}>{kind} ({count})</option>
            ))}
          </select>
          <button
            className="secondary-button"
            type="button"
            disabled={loading}
            onClick={() => {
              setPage(0)
              void loadFiles(0)
            }}
          >
            Cerca
          </button>
        </div>
      </div>
      {error && <div className="runner-error">{error}</div>}
      <div className="table-wrap">
        <table>
          <thead><tr><th>Repository</th><th>Tipo</th><th>Percorso</th><th>Dimensione</th><th>Righe</th><th>Stato</th><th /></tr></thead>
          <tbody>
            {data.items.map((file) => (
              <tr key={`${repository}:${file.path}`}>
                <td><span className="kind">{repository}</span></td>
                <td><span className="kind">{file.type}</span></td>
                <td className="source-path">{file.path}</td>
                <td>{formatBytes(file.sizeBytes)}</td>
                <td>{file.totalLines.toLocaleString()}</td>
                <td>{file.status}</td>
                <td>
                  <button
                    className="secondary-button"
                    type="button"
                    onClick={() => void openFile(file)}
                  >
                    Apri
                  </button>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
        {!loading && data.items.length === 0 && (
          <p className="empty">Nessun file corrisponde ai filtri selezionati.</p>
        )}
      </div>
      <div className="source-pagination">
        <span>{data.total.toLocaleString()} file</span>
        <button
          type="button"
          disabled={loading || page === 0}
          onClick={() => {
            const next = Math.max(0, page - 1)
            setPage(next)
            void loadFiles(next)
          }}
        >← Precedente</button>
        <span>Pagina {page + 1} / {pages}</span>
        <button
          type="button"
          disabled={loading || page + 1 >= pages}
          onClick={() => {
            const next = page + 1
            setPage(next)
            void loadFiles(next)
          }}
        >Successiva →</button>
      </div>

      {selected && (
        <div
          className="source-dialog-backdrop"
          role="presentation"
          onMouseDown={(event) => {
            if (event.currentTarget === event.target) {
              setSelected(null)
              setContent(null)
            }
          }}
        >
          <section
            className="panel source-dialog"
            role="dialog"
            aria-modal="true"
            aria-labelledby="source-dialog-title"
          >
            <div className="panel-header">
              <div>
                <p className="eyebrow">{selected.type} · {selected.path}</p>
                <h2 id="source-dialog-title">{selected.path.split('/').pop()}</h2>
              </div>
              <button
                className="secondary-button"
                type="button"
                onClick={() => {
                  setSelected(null)
                  setContent(null)
                }}
              >
                Chiudi
              </button>
            </div>
            {loadingContent && <p className="empty">Caricamento contenuto…</p>}
            {content && content.binary && (
              <p className="empty">{content.message || 'Anteprima testo non disponibile.'}</p>
            )}
            {content && !content.binary && (
              <pre className="source-code">{content.content}</pre>
            )}
          </section>
        </div>
      )}
    </section>
  )
}

function formatBytes(bytes: number) {
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / 1024 / 1024).toFixed(1)} MB`
}

type GraphNodeView = {
  id: string
  key: string
  label: string
  properties: Record<string, unknown>
}

type GraphRelationshipView = {
  id: string
  source: string
  target: string
  type: string
  properties: Record<string, unknown>
}

type GraphResult = {
  nodes: GraphNodeView[]
  relationships: GraphRelationshipView[]
  total?: number
  offset?: number
  limit?: number
}

type GraphSummary = {
  nodes: number
  relationships: number
  labels: Array<{ label: string, count: number }>
  relationshipTypes: Array<{ type: string, count: number }>
}

type GraphLayer = 'architecture' | 'flows' | 'code' | 'data' | 'focus'

const graphLayers: Array<{ id: GraphLayer, label: string, description: string }> = [
  { id: 'architecture', label: 'Architettura', description: 'Schermate, action, EJB e Spring' },
  { id: 'flows', label: 'Flussi E2E', description: 'Action → servizio → DAO → tabella' },
  { id: 'code', label: 'Codice', description: 'Package, classi e metodi' },
  { id: 'data', label: 'Dati', description: 'Tabelle e accessi DB2' }
]

function graphNodeName(node: GraphNodeView): string {
  const properties = node.properties
  const implementation = String(properties.implementationType
    ?? properties.beanClass
    ?? '')
  const stripPackage = (value: string) =>
    value.split(/[\\/]/).filter(Boolean).at(-1) ?? value
  const className = (value: string) => value.split('.').filter(Boolean).at(-1) ?? value

  switch (node.label) {
    case 'EjbBean':
    case 'SpringBean':
      return implementation ? className(implementation) : className(node.key)
    case 'Class':
      return className(node.key)
    case 'Method':
      return className(node.key)
    case 'Package':
      return node.key.split('.').filter(Boolean).slice(-1)[0] ?? node.key
    case 'SourceEvidence':
    case 'Screen':
      return stripPackage(node.key)
    case 'EndToEndFlow': {
      const action = stripPackage(String(properties.action ?? 'Flow'))
      const table = String(properties.physicalObject ?? '')
      return table ? `${action} → ${table}` : action
    }
    case 'StrutsAction':
      return stripPackage(node.key)
    case 'ObjectFunction':
      return `${node.key}${properties.objectName ? ` · ${properties.objectName}` : ''}`
    default:
      return className(node.key)
  }
}

function KnowledgeGraph({ repository }: { repository: string }) {
  const [query, setQuery] = useState('')
  const [label, setLabel] = useState('')
  const [summary, setSummary] = useState<GraphSummary | null>(null)
  const [graph, setGraph] = useState<GraphResult>({ nodes: [], relationships: [] })
  const [selected, setSelected] = useState<GraphNodeView | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [layer, setLayer] = useState<GraphLayer>('architecture')
  const [showRelationLabels, setShowRelationLabels] = useState(false)
  const [graphOffset, setGraphOffset] = useState(0)

  const defaultLabel = (nextLayer: GraphLayer) => {
    if (nextLayer === 'architecture') return ''
    if (nextLayer === 'flows') return 'EndToEndFlow'
    if (nextLayer === 'code') return 'Class'
    if (nextLayer === 'data') return 'DB2Table'
    return label
  }

  async function explore(search = query, nextOffset = graphOffset) {
    setLoading(true)
    setError('')
    try {
      const params = new URLSearchParams({
        repository,
        q: search,
        label,
        offset: String(nextOffset),
        limit: layer === 'flows' ? '1' : layer === 'focus' ? '24' : '12',
        t: Date.now().toString()
      })
      const result = await getJson<GraphResult>(`/phase4/graph/explore?${params}`)
      setGraph(result)
      setGraphOffset(result.offset ?? nextOffset)
      setSelected(null)
    } catch (caught) {
      setError(caught instanceof Error ? caught.message : 'Unable to query the knowledge graph')
    } finally {
      setLoading(false)
    }
  }

  async function exploreForLayer(nextLabel: string) {
    setLoading(true)
    setError('')
    try {
      const params = new URLSearchParams({
        repository,
        q: '',
        label: nextLabel,
        offset: '0',
        limit: nextLabel === 'EndToEndFlow' ? '1' : '12',
        t: Date.now().toString()
      })
      setGraph(await getJson<GraphResult>(`/phase4/graph/explore?${params}`))
      setGraphOffset(0)
      setQuery('')
    } catch (caught) {
      setError(caught instanceof Error ? caught.message : 'Unable to load graph layer')
    } finally {
      setLoading(false)
    }
  }

  async function inspect(node: GraphNodeView) {
    setSelected(node)
    setLoading(true)
    setError('')
    try {
      const params = new URLSearchParams({
        repository,
        key: node.key,
        limit: '24',
        t: Date.now().toString()
      })
      setGraph(await getJson<GraphResult>(
        `/phase4/graph/neighborhood?${params}`
      ))
      setLayer('focus')
    } catch (caught) {
      setError(caught instanceof Error ? caught.message : 'Unable to load node neighborhood')
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => {
    Promise.all([
      getJson<GraphSummary>(
        `/phase4/graph/summary?repository=${encodeURIComponent(repository)}`
      ),
      getJson<GraphResult>(
        `/phase4/graph/explore?repository=${encodeURIComponent(repository)}&limit=12`
      )
    ]).then(([graphSummary, initialGraph]) => {
      setSummary(graphSummary)
      setGraph(initialGraph)
    }).catch((caught: unknown) => {
      setError(caught instanceof Error ? caught.message : 'Unable to load knowledge graph')
    }).finally(() => setLoading(false))
  }, [repository])

  const visibleNodeIds = new Set<string>()
  const prioritizedNodes = [...graph.nodes].sort((left, right) => {
    if (selected?.id === left.id) return -1
    if (selected?.id === right.id) return 1
    return layerScore(left) - layerScore(right)
  }).slice(0, 24)
  prioritizedNodes.forEach((node) => visibleNodeIds.add(node.id))
  const visibleRelationships = graph.relationships
    .filter((relationship) =>
      visibleNodeIds.has(relationship.source)
      && visibleNodeIds.has(relationship.target)
      && visibleRelationship(relationship.type, layer))
    .slice(0, 36)

  function layerScore(node: GraphNodeView) {
    const preferred = layer === 'architecture'
      ? ['StrutsAction', 'EjbBean', 'SpringBean', 'Screen']
      : layer === 'flows'
        ? ['StrutsAction', 'Servlet', 'Class', 'EjbBean', 'SpringBean',
          'Method', 'DB2Table', 'ObjectFunction', 'EndToEndFlow']
        : layer === 'code'
          ? ['Package', 'Class', 'Method', 'SourceEvidence']
          : ['DB2Table', 'Method', 'EndToEndFlow', 'Class']
    const index = preferred.indexOf(node.label)
    return index < 0 ? 10 : index
  }

  const flowPositions = layer === 'flows'
    ? layeredFlowPositions(prioritizedNodes, visibleRelationships)
    : new Map<string, { x: number; y: number }>()
  const nodes: Node[] = prioritizedNodes.map((node, index) => {
    const column = index % 6
    const row = Math.floor(index / 6)
    const focused = selected?.id === node.id
    const nonFocusedIndex = prioritizedNodes.filter((item) =>
      item.id !== selected?.id
    ).findIndex((item) => item.id === node.id)
    const position = flowPositions.get(node.id) ?? (focused
      ? { x: 0, y: 0 }
      : selected
        ? radialPosition(
          Math.max(0, nonFocusedIndex),
          Math.max(1, prioritizedNodes.length - 1),
          680,
          430
        )
        : { x: column * 310, y: row * 150 })
    return {
      id: node.id,
      position,
      data: {
        label: graphNodeName(node),
        kind: node.label,
        node
      },
      style: {
        background: node.label === 'DB2Table' ? '#3a2c14'
          : node.label === 'ObjectFunction' ? '#3a1f3f'
          : node.label === 'StrutsAction' ? '#173b54'
            : node.label === 'EjbBean' || node.label === 'SpringBean' ? '#263052'
              : '#10283d',
        color: '#eaf7fb',
        border: node.label === 'EndToEndFlow' ? '2px solid #55c895'
          : '1px solid #20c4d8',
        borderRadius: 8,
        padding: 12,
        width: 250,
        minHeight: 72,
        boxSizing: 'border-box',
        display: 'flex',
        alignItems: 'center',
        justifyContent: 'center',
        textAlign: 'center',
        whiteSpace: 'normal',
        overflowWrap: 'anywhere',
        wordBreak: 'break-word',
        lineHeight: 1.35
      }
    }
  })
  const edges: Edge[] = visibleRelationships.map((relationship) => ({
    id: relationship.id,
    source: relationship.source,
    target: relationship.target,
    label: showRelationLabels ? relationship.type : undefined,
    type: 'smoothstep',
    animated: relationship.type === 'INVOKES_EJB'
      || relationship.type === 'INVOKES_SPRING'
      || relationship.type === 'TRIGGERS_FLOW',
    style: { strokeWidth: selected ? 1.8 : 1.2, opacity: 0.78 },
    labelStyle: { fill: '#9edfe8', fontSize: 10 },
    labelBgStyle: { fill: '#091725', fillOpacity: 0.9 }
  }))

  return (
    <section className="knowledge-map">
      <div className="knowledge-toolbar panel">
        <form onSubmit={(event) => {
          event.preventDefault()
          setGraphOffset(0)
          void explore(query, 0)
        }}>
          <input
            className="search"
            value={query}
            onChange={(event) => setQuery(event.target.value)}
            placeholder="Cerca action, classe, EJB, metodo, tabella..."
          />
          <select value={label} onChange={(event) => setLabel(event.target.value)}>
            <option value="">Tutti i tipi</option>
            {summary?.labels.map((item) => (
              <option key={item.label} value={item.label}>
                {item.label} ({item.count})
              </option>
            ))}
          </select>
          <button type="submit" disabled={loading}>
            {loading ? 'Ricerca…' : 'Interroga'}
          </button>
        </form>
        <div className="knowledge-layers" role="tablist" aria-label="Viste del knowledge graph">
          {graphLayers.map((item) => (
            <button
              key={item.id}
              type="button"
              role="tab"
              aria-selected={layer === item.id}
              className={layer === item.id ? 'active' : ''}
              onClick={() => {
                const nextLabel = defaultLabel(item.id)
                setLayer(item.id)
                setLabel(nextLabel)
                setSelected(null)
                void exploreForLayer(nextLabel)
              }}
            >
              <strong>{item.label}</strong>
              <small>{item.description}</small>
            </button>
          ))}
          {layer === 'focus' && selected && (
            <button
              type="button"
              className="knowledge-back"
              onClick={() => {
                setLayer('architecture')
                setLabel('StrutsAction')
                setSelected(null)
                void exploreForLayer('StrutsAction')
              }}
            >
              ← Torna alla panoramica
            </button>
          )}
        </div>
        <div className="knowledge-stats">
          <span>{summary?.nodes.toLocaleString() ?? '-'} nodi</span>
          <span>{summary?.relationships.toLocaleString() ?? '-'} relazioni</span>
          <span>{nodes.length} nodi visibili</span>
          <span>{edges.length} relazioni visibili</span>
          <label className="relation-toggle">
            <input
              type="checkbox"
              checked={showRelationLabels}
              onChange={(event) => setShowRelationLabels(event.target.checked)}
            />
            Etichette relazioni
          </label>
        </div>
        {layer === 'flows' && label === 'EndToEndFlow' && (
          <div className="graph-flow-navigation">
            <button
              type="button"
              disabled={loading || graphOffset === 0}
              onClick={() => void explore(query, graphOffset - 1)}
            >
              ← Flusso precedente
            </button>
            <strong>
              Flusso {Math.min(graphOffset + 1, graph.total ?? 0)}
              {' '}di {(graph.total ?? 0).toLocaleString()}
            </strong>
            <button
              type="button"
              disabled={loading
                || !graph.total
                || graphOffset + 1 >= graph.total}
              onClick={() => void explore(query, graphOffset + 1)}
            >
              Flusso successivo →
            </button>
          </div>
        )}
        {error && <div className="runner-error">{error}</div>}
      </div>
      <div className="knowledge-workspace">
        <div className="graph-panel">
          <ReactFlow
            nodes={nodes}
            edges={edges}
            fitView
            nodesDraggable
            minZoom={0.2}
            onNodeClick={(_event, clicked) => {
              const node = clicked.data.node as GraphNodeView
              void inspect(node)
            }}
          >
            <Background />
            <Controls />
            <MiniMap />
          </ReactFlow>
          {!loading && graph.nodes.length === 0 && (
            <p className="graph-empty">Nessun nodo trovato per la ricerca.</p>
          )}
        </div>
        <aside className="panel graph-details">
          <p className="eyebrow">NODE EVIDENCE</p>
          <h2>{selected ? graphNodeName(selected) : 'Seleziona un nodo'}</h2>
          {selected ? (
            <>
              <span className="kind">{selected.label}</span>
              <dl>
                {Object.entries(selected.properties)
                  .filter(([key, value]) =>
                    key !== 'loadGeneration'
                    && !(key === 'key' && /^[a-f0-9]{64}$/i.test(String(value))))
                  .map(([key, value]) => (
                  <div key={key}>
                    <dt>{key}</dt>
                    <dd>{String(value)}</dd>
                  </div>
                ))}
              </dl>
            </>
          ) : (
            <p className="empty">
              Cerca un componente o seleziona un nodo per espandere il suo
              vicinato, le chiamate e la provenienza sorgente.
            </p>
          )}
        </aside>
      </div>
    </section>
  )
}

function visibleRelationship(type: string, layer: GraphLayer) {
  if (layer === 'focus') return true
  const allowed: Record<Exclude<GraphLayer, 'focus'>, Set<string>> = {
    architecture: new Set([
      'TRIGGERS_FLOW', 'INVOKES_EJB', 'INVOKES_SPRING',
      'IMPLEMENTED_BY', 'ROUTES_TO'
    ]),
    flows: new Set([
      'TRIGGERS_FLOW', 'INVOKES_EJB', 'INVOKES_SPRING',
      'IMPLEMENTED_BY', 'EXECUTES_METHOD', 'CALLS', 'PART_OF_FLOW',
      'ACCESSES_DB2', 'READS_TABLE', 'WRITES_TABLE', 'RESOLVES_FUNCTION'
    ]),
    code: new Set(['CONTAINS', 'CALLS', 'IMPLEMENTED_BY', 'PROVENANCE']),
    data: new Set([
      'READS_TABLE', 'WRITES_TABLE', 'ACCESSES_DB2',
      'PART_OF_FLOW', 'EXECUTES_METHOD'
    ])
  }
  return allowed[layer].has(type)
}

function radialPosition(index: number, total: number, radiusX: number, radiusY: number) {
  const angle = (Math.PI * 2 * index) / Math.max(1, total)
  return {
    x: Math.cos(angle) * radiusX,
    y: Math.sin(angle) * radiusY
  }
}

function layeredFlowPositions(
    graphNodes: GraphNodeView[],
    relationships: GraphRelationshipView[]) {
    const ids = new Set(graphNodes.map((node) => node.id))
    const outgoing = new Map<string, string[]>()
    const incoming = new Map<string, number>()
    graphNodes.forEach((node) => incoming.set(node.id, 0))
    relationships.forEach((relationship) => {
      if (!ids.has(relationship.source) || !ids.has(relationship.target)) return
      outgoing.set(relationship.source, [
        ...(outgoing.get(relationship.source) ?? []),
        relationship.target
      ])
      incoming.set(relationship.target, (incoming.get(relationship.target) ?? 0) + 1)
    })
    const depth = new Map<string, number>()
    const queue = graphNodes
      .filter((node) => (incoming.get(node.id) ?? 0) === 0
        || node.label === 'StrutsAction'
        || node.label === 'Servlet')
      .map((node) => node.id)
    queue.forEach((id) => depth.set(id, 0))
    if (queue.length === 0 && graphNodes[0]) {
      queue.push(graphNodes[0].id)
      depth.set(graphNodes[0].id, 0)
    }
    for (let cursor = 0; cursor < queue.length; cursor++) {
      const current = queue[cursor]
      const nextDepth = (depth.get(current) ?? 0) + 1
      for (const target of outgoing.get(current) ?? []) {
        if (!depth.has(target) || (depth.get(target) ?? 0) < nextDepth) {
          depth.set(target, nextDepth)
          if (!queue.includes(target)) queue.push(target)
        }
      }
    }
    graphNodes.forEach((node) => {
      if (!depth.has(node.id)) depth.set(node.id, 0)
    })
    const rows = new Map<number, GraphNodeView[]>()
    graphNodes.forEach((node) => {
      const level = depth.get(node.id) ?? 0
      rows.set(level, [...(rows.get(level) ?? []), node])
    })
    const positions = new Map<string, { x: number; y: number }>()
    for (const [level, levelNodes] of rows) {
      levelNodes.sort((left, right) => left.key.localeCompare(right.key))
      levelNodes.forEach((node, index) => {
        positions.set(node.id, {
          x: level * 330,
          y: index * 150 - ((levelNodes.length - 1) * 150) / 2
        })
      })
    }
  return positions
}

function FlowViewer({ repository }: { repository: string }) {
  const [query, setQuery] = useState('')
  const [action, setAction] = useState('')
  const [service, setService] = useState('')
  const [table, setTable] = useState('')
  const [status, setStatus] = useState('')
  const [objectFunction, setObjectFunction] = useState('')
  const [page, setPage] = useState(0)
  const [flows, setFlows] = useState<Fact[]>([])
  const [total, setTotal] = useState(0)
  const [actions, setActions] = useState<string[]>([])
  const [services, setServices] = useState<string[]>([])
  const [tables, setTables] = useState<string[]>([])
  const [objectFunctions, setObjectFunctions] = useState<string[]>([])
  const [resolved, setResolved] = useState(0)
  const [unresolved, setUnresolved] = useState(0)
  const [loading, setLoading] = useState(true)
  const [loadError, setLoadError] = useState('')

  const loadFlows = (nextPage = page) => {
    setLoading(true)
    setLoadError('')
    const params = new URLSearchParams({
      repository,
      q: query,
      action,
      service,
      table,
      status,
      objectFunction,
      offset: String(nextPage * 100),
      limit: '100',
      t: Date.now().toString()
    })
    return getJson<{
      total: number
      items: Fact[]
      actions: string[]
      services: string[]
      tables: string[]
      objectFunctions: string[]
      resolved: number
      unresolved: number
    }>(`/api/e2e-flows?${params}`)
      .then((result) => {
        setFlows(result.items)
        setTotal(result.total)
        setActions(result.actions)
        setServices(result.services)
        setTables(result.tables)
        setObjectFunctions(result.objectFunctions)
        setResolved(result.resolved)
        setUnresolved(result.unresolved)
      })
      .catch((caught: unknown) => {
        setLoadError(caught instanceof Error
          ? caught.message
          : 'Unable to load end-to-end flows')
      })
      .finally(() => setLoading(false))
  }

  useEffect(() => {
    if (!repository) return
    setPage(0)
    void loadFlows(0)
  }, [repository])

  const pages = Math.max(1, Math.ceil(total / 100))

  return (
    <section className="panel flow-viewer">
      <div className="panel-header">
        <div><p className="eyebrow">VERTICAL FLOW</p><h2>E2E correlations</h2></div>
        <div className="panel-actions">
          <span className="runner-count">{loading ? 'Loading…' : `${total.toLocaleString()} flussi`}</span>
          <button
            className="secondary-button"
            type="button"
            onClick={() => void loadFlows(page)}
            disabled={loading}
          >
            Aggiorna
          </button>
        </div>
      </div>
      <div className="flow-filters">
        <span className="kind">{repository || 'Repository non selezionato'}</span>
        <input
          className="search"
          value={query}
          onChange={(event) => setQuery(event.target.value)}
          placeholder="Cerca action, servlet, servizio, DAO o tabella..."
        />
        <select value={action} onChange={(event) => setAction(event.target.value)}>
          <option value="">Tutti gli ingressi ({actions.length})</option>
          {actions.map((value) => <option key={value} value={value}>{value}</option>)}
        </select>
        <select value={service} onChange={(event) => setService(event.target.value)}>
          <option value="">Tutti i servizi ({services.length})</option>
          {services.map((value) => <option key={value} value={value}>{value}</option>)}
        </select>
        <select value={table} onChange={(event) => setTable(event.target.value)}>
          <option value="">Tutte le tabelle ({tables.length})</option>
          {tables.map((value) => <option key={value} value={value}>{value}</option>)}
        </select>
        <select value={status} onChange={(event) => setStatus(event.target.value)}>
          <option value="">Risolti + irrisolti</option>
          <option value="resolved">Risolti ({resolved})</option>
          <option value="unresolved">Irrisolti ({unresolved})</option>
        </select>
        <select value={objectFunction}
          onChange={(event) => setObjectFunction(event.target.value)}>
          <option value="">Tutti gli oggetto-funzione ({objectFunctions.length})</option>
          {objectFunctions.map((value) => (
            <option key={value} value={value}>{value}</option>
          ))}
        </select>
        <button className="run-button" type="button" onClick={() => {
          setPage(0)
          void loadFlows(0)
        }} disabled={loading || !repository}>
          Applica filtri
        </button>
      </div>
      {loadError && <div className="runner-error">{loadError}</div>}
      {flows.map((flow, index) => (
        <div className="flow-card" key={index}>
          {flow.objectFunction ? (
            <>
              <span title={flow.entryClass}>
                {flow.entryType === 'SERVLET' ? 'Servlet ' : 'Struts '}
                {flow.entryName || flow.entryClass || 'Unresolved entry point'}
              </span>
              <b>→</b>
              <span>{flow.callPath?.slice(-2, -1)[0] || flow.declaringMethod || 'Unresolved call'}</span>
              <b>→</b>
              <span className="object-function">{flow.objectFunction}</span>
              <b>→</b>
              <span>{flow.declaringType || 'Unresolved backend'}</span>
              <small>
                {flow.resolutionKind || 'UNKNOWN'} · {flow.sourceFile}:{flow.line}
              </small>
            </>
          ) : (
            <>
          <span title={flow.actionType}>
            {flow.presentationType === 'SERVLET' ? 'Servlet ' : 'Struts '}
            {flow.strutsAction || flow.servletName || 'Unresolved entry point'}
          </span>
          <b>→</b>
          <span>{flow.ejbBean || flow.springBean || 'Unresolved service'}</span>
          <b>→</b>
          <span>{flow.daoMethod || 'Unresolved DAO'}</span>
          <b>→</b>
          <span>{flow.physicalObject || 'Unresolved DB2'}</span>
          <small>
            {flow.actionType || 'Entry point type unresolved'}
            {flow.transactionInfo ? ` · ${flow.transactionInfo}` : ''}
          </small>
            </>
          )}
        </div>
      ))}
      {!loading && flows.length === 0 && !loadError && (
        <p className="empty">Nessun flusso corrisponde ai filtri selezionati.</p>
      )}
      <div className="flow-pagination">
        <button type="button" disabled={loading || page === 0} onClick={() => {
          const next = page - 1
          setPage(next)
          void loadFlows(next)
        }}>← Precedente</button>
        <span>Pagina {page + 1} / {pages}</span>
        <button type="button" disabled={loading || page + 1 >= pages} onClick={() => {
          const next = page + 1
          setPage(next)
          void loadFlows(next)
        }}>Successiva →</button>
      </div>
    </section>
  )
}

function BusinessRules({
  repository,
  facts: _facts
}: { repository: string; facts: Fact[] }) {
  const [rules, setRules] = useState<Fact[]>([])
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')

  async function loadRules() {
    setLoading(true)
    setError('')
    try {
      const concepts = await getJson<Fact[]>(
        `/api/pipeline/facts?repository=${encodeURIComponent(repository)}&kind=BUSINESS_CONCEPT&limit=5000&t=${Date.now()}`
      )
      setRules(concepts.filter((concept) =>
        concept.conceptKind === 'BUSINESS_RULE'
      ))
    } catch (caught) {
      setError(caught instanceof Error
        ? caught.message
        : 'Unable to load business rules')
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => {
    void loadRules()
  }, [repository])

  return (
    <section className="panel business-rules">
      <div className="panel-header">
        <div>
          <p className="eyebrow">BUSINESS DISCOVERY</p>
          <h2>Business Rule Catalog</h2>
        </div>
        <div className="panel-actions">
          <span className="runner-count">{loading ? 'Loading…' : rules.length}</span>
          <button
            className="secondary-button"
            type="button"
            disabled={loading}
            onClick={() => void loadRules()}
          >
            Aggiorna
          </button>
        </div>
      </div>
      {error && <div className="runner-error">{error}</div>}
      <div className="table-wrap">
        <table>
          <thead>
            <tr>
              <th>Regola</th>
              <th>Area funzionale</th>
              <th>Descrizione</th>
              <th>Evidenza</th>
            </tr>
          </thead>
          <tbody>
            {rules.map((rule, index) => (
              <tr key={`${rule.name}-${index}`}>
                <td><strong>{rule.name || 'Unnamed rule'}</strong></td>
                <td><span className="kind">{rule.functionalArea || 'General Business'}</span></td>
                <td>{rule.description || '-'}</td>
                <td className="evidence-list">
                  {(rule.evidenceRefs?.length
                    ? rule.evidenceRefs
                    : [rule.sourceFile || rule.artifact || '-']
                  ).map((evidence, evidenceIndex) => (
                    <span key={`${evidence}-${evidenceIndex}`}>{evidence}</span>
                  ))}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
        {!loading && rules.length === 0 && !error && (
          <p className="empty">
            Nessuna business rule disponibile. Eseguire Semantic AI Extraction
            e poi Business discovery.
          </p>
        )}
      </div>
    </section>
  )
}

function Db2Lineage({
  repository,
  facts: _facts
}: { repository: string; facts: Fact[] }) {
  const [rows, setRows] = useState<Fact[]>([])
  const [loading, setLoading] = useState(true)
  const [loadError, setLoadError] = useState('')

  const loadRows = () => {
    setLoading(true)
    setLoadError('')
    return getJson<Fact[]>(`/api/pipeline/facts?repository=${encodeURIComponent(repository)}&kind=DB2_QUERY&limit=5000&t=${Date.now()}`)
      .then(setRows)
      .catch((caught: unknown) => {
        setLoadError(caught instanceof Error
          ? caught.message
          : 'Unable to load DB2 lineage facts')
      })
      .finally(() => setLoading(false))
  }

  useEffect(() => {
    void loadRows()
  }, [repository])

  return (
    <section className="panel">
      <div className="panel-header">
        <div><p className="eyebrow">PHYSICAL LINEAGE</p><h2>DB2 Data Lineage</h2></div>
        <div className="panel-actions">
          <span className="runner-count">{loading ? 'Loading…' : rows.length}</span>
          <button
            className="secondary-button"
            type="button"
            onClick={() => void loadRows()}
            disabled={loading}
          >
            Aggiorna
          </button>
        </div>
      </div>
      {loadError && <div className="runner-error">{loadError}</div>}
      <div className="table-wrap">
        <table><thead><tr><th>Method</th><th>SQL / Tables</th><th>Operation</th><th>Source</th></tr></thead>
          <tbody>{rows.map((row, index) => (
            <tr key={index}>
              <td>{row.name || row.table || '-'}</td>
              <td className="mono" title={row.sqlText || ''}>{row.sqlText || row.table || '-'}</td>
              <td>{row.operation || '-'}</td>
              <td>{row.sourceFile || '-'}</td>
            </tr>
          ))}</tbody>
        </table>
        {!loading && rows.length === 0 && !loadError && (
          <p className="empty">Nessun fatto DB2_QUERY trovato. Eseguire la pipeline DB2 Lineage.</p>
        )}
      </div>
    </section>
  )
}

function EjbCatalog({ repository }: { repository: string }) {
  const [beans, setBeans] = useState<Fact[]>([])
  const [loading, setLoading] = useState(true)
  const [loadError, setLoadError] = useState('')

  useEffect(() => {
    Promise.all([
      getJson<Fact[]>(`/api/pipeline/facts?repository=${encodeURIComponent(repository)}&kind=EJB_BEAN&limit=500`),
      getJson<Fact[]>(`/api/pipeline/facts?repository=${encodeURIComponent(repository)}&kind=EJB_BINDING&limit=500`)
    ]).then(([annotated, descriptors]) => {
      setBeans([...annotated, ...descriptors])
    }).catch((caught: unknown) => {
      setLoadError(caught instanceof Error ? caught.message : 'Unable to load EJB facts')
    }).finally(() => setLoading(false))
  }, [repository])

  return (
    <section className="panel">
      <div className="panel-header">
        <div>
          <p className="eyebrow">EJB / JNDI</p>
          <h2>Enterprise Java Beans</h2>
        </div>
        <span className="runner-count">{loading ? 'Loading…' : beans.length}</span>
      </div>
      {loadError && <div className="runner-error">{loadError}</div>}
      <div className="table-wrap">
        <table>
          <thead><tr><th>EJB</th><th>Source</th><th>Artifact</th></tr></thead>
          <tbody>{beans.map((bean, index) => (
            <tr key={`${bean.name}-${index}`}>
              <td>{bean.name || '-'}</td>
              <td>{bean.sourceFile || '-'}</td>
              <td className="mono">{bean.artifact}</td>
            </tr>
          ))}</tbody>
        </table>
        {!loading && beans.length === 0 && (
          <p className="empty">No EJB_BEAN or EJB_BINDING facts found.</p>
        )}
      </div>
    </section>
  )
}

type PipelineRunStatus = 'pending' | 'running' | 'completed' | 'failed'

type PipelineStep = {
  label: string
  endpoint: string
  requiresAi?: boolean
  params: (repository: string, output: string, aiNodeUrl: string) => URLSearchParams
}

type PipelineRun = {
  label: string
  status: PipelineRunStatus
  detail?: string
}

type RepositoryOption = {
  name: string
  sourcePath: string
  outputDirectory: string
}

type SemanticJob = {
  active: boolean
  id?: string
  state?: 'QUEUED' | 'RUNNING' | 'CANCELLING' |
    'COMPLETED' | 'FAILED' | 'CANCELLED'
  processed?: number
  total?: number
  progressPercent?: number
  startedAt?: string
  finishedAt?: string
  error?: string
  summary?: Record<string, unknown>
}

type SemanticDomain = {
  domain: string
  module: string
  candidates: number
  triageReasons: Record<string, number>
  packages: string[]
  javaSources: Array<{
    sourceFile: string
    classes: string[]
  }>
}

type SemanticCandidate = {
  domain: string
  module: string
  sourceFile: string
  declaringType: string
  methodName: string
  line: number
  cyclomaticComplexity: number
  triageReason: string
}

type SemanticScopeInput = {
  domain?: string
  module?: string
  packagePrefix?: string
  triageReason?: string
  sourceFile?: string
  methodName?: string
  line?: number
  offset?: number
  limit?: number
}

type AiProvider = 'ollama' | 'lmstudio' | 'llamacpp' | 'openai'

const aiProviderDefaults: Record<AiProvider, string> = {
  ollama: 'http://host.docker.internal:11434',
  lmstudio: 'http://host.docker.internal:1234',
  llamacpp: 'http://host.docker.internal:8080',
  openai: 'https://api.openai.com'
}

const aiSetupSessionKey = 'reverse-code.ai-setup'

function readAiSetupSession(): { provider: AiProvider; url: string } {
  try {
    const parsed = JSON.parse(
      window.sessionStorage.getItem(aiSetupSessionKey) || '{}'
    ) as { provider?: unknown; url?: unknown }
    const provider: AiProvider = parsed.provider === 'lmstudio'
      || parsed.provider === 'llamacpp'
      || parsed.provider === 'openai'
      ? parsed.provider
      : 'ollama'
    return {
      provider,
      url: typeof parsed.url === 'string' && parsed.url.trim()
        ? parsed.url
        : aiProviderDefaults[provider]
    }
  } catch {
    return { provider: 'ollama', url: aiProviderDefaults.ollama }
  }
}

const semanticCatalogSessionKey = 'reverse-code.semantic-catalog'

function readSemanticCatalogSession(): {
  repository: string
  catalog: SemanticDomain[]
} | null {
  try {
    const saved = window.sessionStorage.getItem(semanticCatalogSessionKey)
    if (!saved) return null
    const parsed = JSON.parse(saved) as {
      repository?: unknown
      catalog?: unknown
    }
    if (typeof parsed.repository !== 'string' || !Array.isArray(parsed.catalog)) {
      return null
    }
    return {
      repository: parsed.repository,
      catalog: (parsed.catalog as SemanticDomain[]).map((domain) => ({
        ...domain,
        javaSources: []
      }))
    }
  } catch {
    return null
  }
}

const pipelineSteps: PipelineStep[] = [
  {
    label: 'Source discovery',
    endpoint: '/api/pipelines/source-discovery',
    params: (repository, output) => new URLSearchParams({
      repository,
      report: `${output}/repository_inventory_summary.json`
    })
  },
  {
    label: 'Struts and JSP discovery',
    endpoint: '/api/pipelines/struts-web-discovery',
    params: (repository, output) => new URLSearchParams({
      repository,
      output: `${output}/struts-output.jsonl`
    })
  },
  {
    label: 'EJB and JNDI discovery',
    endpoint: '/api/pipelines/ejb-jndi-discovery',
    params: (repository, output) => new URLSearchParams({
      repository,
      output: `${output}/ejb-output.jsonl`
    })
  },
  {
    label: 'Spring discovery',
    endpoint: '/api/pipelines/spring-discovery',
    params: (repository, output) => new URLSearchParams({
      repository,
      output: `${output}/spring-output.jsonl`
    })
  },
  {
    label: 'DB2 catalog',
    endpoint: '/api/pipelines/phase3/db2/catalog',
    params: (repository, output) => new URLSearchParams({
      mode: 'OFFLINE_DDL',
      directory: repository,
      output: `${output}/db2-catalog.jsonl`
    })
  },
  {
    label: 'DB2 SQL and lineage',
    endpoint: '/api/pipelines/db2-lineage',
    params: (repository, output) => new URLSearchParams({
      repository,
      output: `${output}/db2-lineage-output.jsonl`
    })
  },
  {
    label: 'Call graph',
    endpoint: '/api/pipelines/call-graph',
    params: (repository, output) => new URLSearchParams({
      repository,
      output: `${output}/callgraph-output.jsonl`
    })
  },
  {
    label: 'Object-function flows',
    endpoint: '/api/pipelines/object-function-flows',
    params: (repository, output) => new URLSearchParams({
      repository,
      webOutput: `${output}/struts-output.jsonl`,
      output: `${output}/object-function-flow-output.jsonl`
    })
  },
  {
    label: 'End-to-end flows',
    endpoint: '/api/pipelines/enterprise-e2e-flow',
    params: (_repository, output) => new URLSearchParams({
      pipelineOutputDirectory: output,
      output: `${output}/enterprise-e2e-output.jsonl`
    })
  },
  {
    label: 'Neo4j batch graph',
    endpoint: '/api/pipelines/knowledge-graph',
    params: (_repository, output) => new URLSearchParams({
      pipelineOutputDirectory: output,
      outputDirectory: `${output}/graph`
    })
  },
  {
    label: 'Load graph into Neo4j',
    endpoint: '/phase4/graph/load',
    params: (_repository, output) => new URLSearchParams({
      graphDirectory: `${output}/graph`
    })
  },
  {
    label: 'Semantic AI extraction',
    endpoint: '/api/pipelines/semantic-extraction',
    requiresAi: true,
    params: (repository, output, aiNodeUrl) => new URLSearchParams({
      repository,
      outputDirectory: `${output}/semantic`,
      aiNodeUrl
    })
  },
  {
    label: 'Business discovery',
    endpoint: '/api/pipelines/business-discovery',
    params: (_repository, output) => new URLSearchParams({
      pipelineOutputDirectory: output,
      output: `${output}/business-discovery-output.jsonl`
    })
  },
  {
    label: 'Technology-agnostic model',
    endpoint: '/api/pipelines/technology-agnostic-model',
    params: (_repository, output) => new URLSearchParams({
      pipelineOutputDirectory: output,
      output: `${output}/agnostic-model-output.jsonl`
    })
  },
  {
    label: 'Modernization and DDD',
    endpoint: '/api/pipelines/modernization-ddd',
    params: (_repository, output) => new URLSearchParams({
      pipelineOutputDirectory: output,
      outputDirectory: `${output}/modernization`
    })
  },
  {
    label: 'Documentation',
    endpoint: '/api/pipelines/documentation',
    params: (_repository, output) => new URLSearchParams({
      pipelineOutputDirectory: output,
      outputDirectory: `${output}/generated-documentation`
    })
  }
]

const node1PipelineSteps = pipelineSteps.filter((step) => !step.requiresAi)
const semanticAiStep = pipelineSteps.find((step) => step.requiresAi)

async function postPipeline(
  step: PipelineStep,
  repository: string,
  output: string,
  aiNodeUrl: string,
  additionalParams?: URLSearchParams
) {
  const params = step.params(repository, output, aiNodeUrl)
  additionalParams?.forEach((value, key) => params.set(key, value))
  const response = await fetch(
    `${step.endpoint}?${params.toString()}`,
    { method: 'POST' }
  )
  const body = await response.text()
  if (!response.ok) {
    throw new Error(`HTTP ${response.status}: ${body || response.statusText}`)
  }
  return body
}

function PipelineRunner({
  repositories,
  repository,
  onRepositoryChange
}: {
  repositories: RepositoryOption[]
  repository: string
  onRepositoryChange: (repository: string) => void
}) {
  const [savedCatalog] = useState(readSemanticCatalogSession)
  const [savedAiSetup] = useState(readAiSetupSession)
  const repositoriesLoading = repositories.length === 0
  const [output, setOutput] = useState('')
  const [aiProvider, setAiProvider] = useState<AiProvider>(savedAiSetup.provider)
  const [aiNodeUrl, setAiNodeUrl] = useState(savedAiSetup.url)
  const [aiApiKey, setAiApiKey] = useState('')
  const [aiModels, setAiModels] = useState<string[]>([])
  const [aiModel, setAiModel] = useState('')
  const [aiModelsLoading, setAiModelsLoading] = useState(false)
  const [aiCatalog, setAiCatalog] = useState<SemanticDomain[]>(
    savedCatalog?.catalog || []
  )
  const [aiJavaSources, setAiJavaSources] = useState<Array<{
    sourceFile: string
    classes: string[]
    domain: string
    module: string
  }>>([])
  const [aiCandidates, setAiCandidates] = useState<SemanticCandidate[]>([])
  const [aiCandidateOffset, setAiCandidateOffset] = useState(0)
  const [aiCandidatesLoaded, setAiCandidatesLoaded] = useState(false)
  const [aiCatalogLoading, setAiCatalogLoading] = useState(false)
  const [aiDomain, setAiDomain] = useState('')
  const [aiModule, setAiModule] = useState('')
  const [aiPackage, setAiPackage] = useState('')
  const [aiReason, setAiReason] = useState('')
  const [aiSource, setAiSource] = useState('')
  const [aiMethod, setAiMethod] = useState('')
  const [aiOffset, setAiOffset] = useState(0)
  const [aiLimit, setAiLimit] = useState(5000)
  const [runs, setRuns] = useState<PipelineRun[]>(
    pipelineSteps.map((step) => ({ label: step.label, status: 'pending' }))
  )
  const [running, setRunning] = useState<'node1' | 'ai' | null>(null)
  const [semanticJob, setSemanticJob] = useState<SemanticJob | null>(null)
  const [error, setError] = useState('')

  useEffect(() => {
    sessionStorage.setItem(aiSetupSessionKey, JSON.stringify({
      provider: aiProvider,
      url: aiNodeUrl
    }))
  }, [aiProvider, aiNodeUrl])

  useEffect(() => {
    const selected = repositories.find((item) => item.sourcePath === repository)
    setOutput(selected?.outputDirectory ?? '')
    setAiCatalog([])
    setAiCandidates([])
    setAiCandidatesLoaded(false)
    setAiDomain('')
    setAiModule('')
    setAiPackage('')
    setAiReason('')
    setAiSource('')
    setAiMethod('')
    setAiOffset(0)
    setRuns(pipelineSteps.map((step) => ({ label: step.label, status: 'pending' })))
    sessionStorage.removeItem(semanticCatalogSessionKey)
    if (repository) {
      void loadAiCatalog()
    }
  }, [repository])

  function semanticScope(
      overrides: SemanticScopeInput = {}): URLSearchParams {
    const scope = new URLSearchParams()
    const values: Array<[string, string]> = [
      ['domain', overrides.domain ?? aiDomain],
      ['module', overrides.module ?? aiModule],
      ['packagePrefix', overrides.packagePrefix ?? aiPackage],
      ['triageReason', overrides.triageReason ?? aiReason],
      ['sourceFile', overrides.sourceFile ?? aiSource],
      ['methodName', overrides.methodName ?? aiMethod],
      ['line', String(overrides.line ?? 0)],
      ['offset', String(overrides.offset ?? aiOffset)],
      ['limit', String(overrides.limit ?? aiLimit)]
    ]
    values.forEach(([key, value]) => {
      const normalized = value.trim()
      if (normalized && normalized !== '*') scope.set(key, normalized)
    })
    return scope
  }

  async function executeSteps(
      mode: 'node1' | 'ai',
      scopeOverrides: SemanticScopeInput = {}) {
    if (!repository.trim() || !output.trim()) {
      setError('Selezionare un repository disponibile nel volume Docker.')
      return
    }

    setError('')
    if (mode === 'ai') {
      await startSemanticJob(scopeOverrides)
      return
    }
    setRunning('node1')
    const steps = mode === 'node1'
      ? node1PipelineSteps
      : semanticAiStep ? [semanticAiStep] : []
    const stepLabels = new Set(steps.map((step) => step.label))
    setRuns((current) => current.map((run) =>
      stepLabels.has(run.label)
        ? { label: run.label, status: 'pending' }
        : run
    ))

    for (const step of steps) {
      setRuns((current) => current.map((run) =>
        run.label === step.label ? { ...run, status: 'running' } : run
      ))
      try {
        const detail = await postPipeline(
          step,
          repository.trim(),
          output.trim(),
          aiNodeUrl.trim(),
          undefined
        )
        setRuns((current) => current.map((run) =>
          run.label === step.label ? { ...run, status: 'completed', detail } : run
        ))
      } catch (caught) {
        const detail = caught instanceof Error ? caught.message : 'Errore sconosciuto'
        setRuns((current) => current.map((run) =>
          run.label === step.label ? { ...run, status: 'failed', detail } : run
        ))
        setError(`Pipeline interrotta durante “${step.label}”: ${detail}`)
        setRunning(null)
        return
      }
    }
    setRunning(null)
  }

  async function startSemanticJob(scopeOverrides: SemanticScopeInput = {}) {
    if (!aiModel.trim()) {
      setError('Selezionare un modello disponibile sul Nodo AI.')
      return
    }
    const params = semanticScope(scopeOverrides)
    params.set('repository', repository.trim())
    params.set('outputDirectory', output.trim() + '/semantic')
    params.set('provider', aiProvider)
    params.set('aiNodeUrl', aiNodeUrl.trim())
    params.set('modelName', aiModel.trim())
    if (aiProvider === 'openai' && !aiApiKey.trim()) {
      setError('Inserire la API key per il provider remoto.')
      return
    }
    try {
      const response = await fetch(
        `/api/pipelines/semantic-extraction/jobs?${params}`,
        {
          method: 'POST',
          headers: aiApiKey.trim()
            ? { 'X-AI-API-Key': aiApiKey.trim() }
            : undefined
        }
      )
      const body = await response.json() as SemanticJob & { error?: string }
      if (!response.ok) {
        throw new Error(body.error || `Semantic job failed: ${response.status}`)
      }
      setSemanticJob(body)
      sessionStorage.setItem('reverse-code.semantic-job', body.id || '')
      setRunning('ai')
      setRuns((current) => current.map((run) =>
        run.label === 'Semantic AI extraction'
          ? { ...run, status: 'running', detail: 'Job avviato sul server' }
          : run
      ))
    } catch (caught) {
      setError(caught instanceof Error
        ? caught.message
        : 'Unable to start semantic AI job')
    }
  }

  function applySemanticJob(job: SemanticJob) {
    setSemanticJob(job)
    if (job.active) {
      setRunning('ai')
      setRuns((current) => current.map((run) =>
        run.label === 'Semantic AI extraction'
          ? {
            ...run,
            status: 'running',
            detail: formatSemanticProgress(job)
          }
          : run
      ))
      return
    }
    setRunning((current) => current === 'ai' ? null : current)
    setRuns((current) => current.map((run) => {
      if (run.label !== 'Semantic AI extraction') return run
      if (job.state === 'COMPLETED') {
        return {
          ...run,
          status: 'completed',
          detail: JSON.stringify(job.summary ?? {})
        }
      }
      return {
        ...run,
        status: 'failed',
        detail: job.error || (job.state === 'CANCELLED'
          ? 'Job interrotto dall’operatore'
          : `Job terminato: ${job.state}`)
      }
    }))
    sessionStorage.removeItem('reverse-code.semantic-job')
  }

  async function cancelSemanticJob() {
    if (!semanticJob?.id) return
    try {
      const response = await fetch(
        `/api/pipelines/semantic-extraction/jobs/${semanticJob.id}`,
        { method: 'DELETE' }
      )
      const job = await response.json() as SemanticJob
      if (!response.ok) throw new Error(
        String((job as SemanticJob & { error?: string }).error || response.status)
      )
      applySemanticJob(job)
    } catch (caught) {
      setError(caught instanceof Error
        ? caught.message
        : 'Unable to cancel semantic AI job')
    }
  }

  useEffect(() => {
    let timer: number | undefined
    let disposed = false
    const restore = async () => {
      try {
        const current = await getJson<SemanticJob>(
          '/api/pipelines/semantic-extraction/jobs/current'
        )
        if (disposed || !current.active) return
        applySemanticJob(current)
        timer = window.setInterval(async () => {
          try {
            const updated = await getJson<SemanticJob>(
              `/api/pipelines/semantic-extraction/jobs/${current.id}`
            )
            if (!disposed) applySemanticJob(updated)
            if (!updated.active && timer) {
              window.clearInterval(timer)
              timer = undefined
            }
          } catch {
            // The next page poll or user action will surface a durable error.
          }
        }, 1000)
      } catch (caught) {
        if (!disposed) setError(caught instanceof Error ? caught.message : 'Job status unavailable')
      }
    }
    void restore()
    return () => {
      disposed = true
      if (timer) window.clearInterval(timer)
    }
  }, [])

  useEffect(() => {
    if (!semanticJob?.active || !semanticJob.id) return
    const timer = window.setInterval(async () => {
      try {
        applySemanticJob(await getJson<SemanticJob>(
          `/api/pipelines/semantic-extraction/jobs/${semanticJob.id}`
        ))
      } catch {
        // The restore poll reconnects when the page remains open.
      }
    }, 1000)
    return () => window.clearInterval(timer)
  }, [semanticJob?.id, semanticJob?.active])

  const availableModules = aiCatalog.filter((item) =>
    !aiDomain || item.domain === aiDomain
  )
  const availableReasons = Array.from(new Set(
    availableModules.flatMap((item) => Object.keys(item.triageReasons))
  )).sort()
  const availableJavaSources = aiJavaSources
    .sort((left, right) => left.sourceFile.localeCompare(right.sourceFile))
  const selectedJavaSource = availableJavaSources.find(
    (source) => source.sourceFile === aiSource
  )
  const moduleSelectValue = selectedJavaSource
    ? [
      selectedJavaSource.domain,
      selectedJavaSource.module,
      selectedJavaSource.sourceFile
    ].map(encodeURIComponent).join('::')
    : aiModule

  async function loadAiCatalog() {
    setAiCatalogLoading(true)
    setError('')
    try {
      const params = new URLSearchParams({ repository: repository.trim() })
      const catalog = await getJson<SemanticDomain[]>(
        `/api/pipelines/semantic-domains?${params}`
      )
      setAiCatalog(catalog)
      sessionStorage.setItem(semanticCatalogSessionKey, JSON.stringify({
        repository: repository.trim(),
        catalog
      }))
      setAiCandidates([])
      setAiCandidatesLoaded(false)
      setAiJavaSources([])
    } catch (caught) {
      setError(caught instanceof Error ? caught.message : 'Unable to load semantic catalog')
    } finally {
      setAiCatalogLoading(false)
    }
  }

  useEffect(() => {
    if (!repository || !aiDomain || !aiModule) {
      setAiJavaSources([])
      return
    }
    const controller = new AbortController()
    const params = new URLSearchParams({
      repository: repository.trim(),
      domain: aiDomain,
      module: aiModule
    })
    fetch(`/api/pipelines/semantic-sources?${params}`, {
      signal: controller.signal
    })
      .then(async (response) => {
        if (!response.ok) throw new Error(
          `Unable to load Java sources: ${response.status}`
        )
        const sources = await response.json() as Array<{
          sourceFile: string
          classes: string[]
        }>
        setAiJavaSources(sources.map((source) => ({
          ...source, domain: aiDomain, module: aiModule
        })))
      })
      .catch((caught: unknown) => {
        if (caught instanceof DOMException && caught.name === 'AbortError') return
        setAiJavaSources([])
        setError(caught instanceof Error
          ? caught.message
          : 'Unable to load Java sources')
      })
    return () => controller.abort()
  }, [repository, aiDomain, aiModule])

  async function loadAiCandidates(nextOffset = 0) {
    setAiCatalogLoading(true)
    setError('')
    try {
      const params = semanticScope({ limit: 100, offset: nextOffset })
      params.set('repository', repository.trim())
      setAiCandidates(await getJson<SemanticCandidate[]>(
        `/api/pipelines/semantic-candidates?${params}`
      ))
      setAiCandidateOffset(nextOffset)
      setAiCandidatesLoaded(true)
    } catch (caught) {
      setError(caught instanceof Error ? caught.message : 'Unable to load semantic candidates')
    } finally {
      setAiCatalogLoading(false)
    }
  }

  async function loadAiModels() {
    if (!aiNodeUrl.trim()) {
      setError('Inserire URL Nodo AI prima di interrogare i modelli.')
      return
    }
    if (aiProvider === 'openai' && !aiApiKey.trim()) {
      setError('Inserire la API key per il provider remoto.')
      return
    }
    setAiModelsLoading(true)
    setError('')
    try {
      const params = new URLSearchParams({
        aiNodeUrl: aiNodeUrl.trim(),
        provider: aiProvider
      })
      const response = await fetch(`/api/pipelines/semantic-models?${params}`, {
        headers: aiApiKey.trim()
          ? { 'X-AI-API-Key': aiApiKey.trim() }
          : undefined
      })
      const payload = await response.text()
      if (!response.ok) {
        let message = payload
        try {
          const errorBody = JSON.parse(payload) as { message?: string; error?: string }
          message = errorBody.message || errorBody.error || payload
        } catch {
          // Plain-text error responses are displayed as returned by the backend.
        }
        throw new Error(message || `Impossibile interrogare il Nodo AI: HTTP ${response.status}`)
      }
      const models = JSON.parse(payload) as string[]
      setAiModels(models)
      setAiModel((current) => models.includes(current) ? current : models[0] || '')
      if (models.length === 0) {
        setError('Il Nodo AI è raggiungibile, ma non espone modelli installati.')
      }
    } catch (caught) {
      setAiModels([])
      setAiModel('')
      setError(caught instanceof Error
        ? caught.message
        : 'Impossibile interrogare i modelli del Nodo AI')
    } finally {
      setAiModelsLoading(false)
    }
  }

  return (
    <section className="pipeline-runner">
      <div className="panel node1-runner">
        <div className="panel-header">
          <div>
            <p className="eyebrow">NODO 1 / ANALISI LOCALE</p>
            <h2>Pipeline di discovery deterministiche</h2>
          </div>
          <span className="runner-count">
            {runs.filter((run) =>
              !run.label.includes('Semantic')
              && run.status === 'completed').length}/{node1PipelineSteps.length}
          </span>
        </div>
        <form className="runner-form" onSubmit={(event) => event.preventDefault()}>
          <label>
            <TooltipLabel
              text="Repository montato nel backend"
              description="Repository di primo livello individuati automaticamente nel volume Docker SOURCE_REPOSITORY."
            />
            <select
              value={repository}
              onChange={(event) => {
                const selected = repositories.find(
                  (item) => item.sourcePath === event.target.value
                )
                onRepositoryChange(selected?.sourcePath ?? '')
              }}
              disabled={running !== null || repositoriesLoading}
              required
            >
              <option value="">
                {repositoriesLoading
                  ? 'Ricerca repository nel volume…'
                  : 'Seleziona un repository'}
              </option>
              {repositories.map((item) => (
                <option key={item.name} value={item.sourcePath}>{item.name}</option>
              ))}
            </select>
          </label>
          <label>
            <TooltipLabel
              text="Directory output del repository"
              description="Directory derivata automaticamente dal volume ANALYSIS_OUTPUT: nome repository seguito da _DISCOVER."
            />
            <input
              value={output}
              placeholder="Selezionare un repository"
              readOnly
              required
            />
          </label>
          <div className="runner-help">
            Questa sequenza analizza il repository senza contattare il Nodo AI:
            inventario, Struts, EJB, Spring, DB2, call graph, E2E, Neo4j,
            business discovery e documentazione.
          </div>
          <button
            className="run-button"
            type="button"
            disabled={running !== null || !repository}
            onClick={() => void executeSteps('node1')}
            title="Esegue inventario, parser, DB2, call graph, E2E, Neo4j e documentazione senza chiamare il Nodo AI."
          >
            {running === 'node1' ? 'Nodo 1 in esecuzione…' : 'Esegui pipeline Nodo 1'}
          </button>
        </form>
      </div>

      <div className="panel ai-setup">
        <div className="panel-header">
          <div>
            <p className="eyebrow">SETUP AI</p>
            <h2>Connessione al provider AI</h2>
          </div>
          <span className="runner-count">
            {aiModels.length > 0 ? `${aiModels.length} modelli disponibili` : 'Nessun modello caricato'}
          </span>
        </div>
        <form className="runner-form" onSubmit={(event) => event.preventDefault()}>
          <label>
            <TooltipLabel
              text="Provider AI"
              description="Provider locale o remoto. Tutti i provider usano API OpenAI compatibili per l'inferenza."
            />
            <select
              value={aiProvider}
              onChange={(event) => {
                const nextProvider = event.target.value as AiProvider
                const currentWasDefault = Object.values(aiProviderDefaults)
                  .includes(aiNodeUrl.trim())
                setAiProvider(nextProvider)
                if (!aiNodeUrl.trim() || currentWasDefault) {
                  setAiNodeUrl(aiProviderDefaults[nextProvider])
                }
                setAiModels([])
                setAiModel('')
              }}
              disabled={running !== null}
            >
              <option value="ollama">Ollama</option>
              <option value="lmstudio">LM Studio</option>
              <option value="llamacpp">llama.cpp</option>
              <option value="openai">OpenAI (remoto)</option>
            </select>
          </label>
          <label>
            <TooltipLabel
              text="API key"
              description="Chiave Bearer per autenticare il provider remoto. Rimane in memoria per questa sessione e non viene salvata nel browser."
            />
            <input
              type="password"
              value={aiApiKey}
              onChange={(event) => {
                setAiApiKey(event.target.value)
                setAiModels([])
                setAiModel('')
              }}
              placeholder={aiProvider === 'openai' ? 'sk-…' : 'Opzionale'}
              autoComplete="new-password"
              disabled={running !== null}
              required={aiProvider === 'openai'}
            />
          </label>
          <label>
            <TooltipLabel
              text="URL Nodo AI"
              description="Endpoint del provider selezionato. Da container usare host.docker.internal per un servizio sull'host."
            />
            <input
              value={aiNodeUrl}
              onChange={(event) => {
                setAiNodeUrl(event.target.value)
                setAiModels([])
                setAiModel('')
              }}
              placeholder={aiProviderDefaults[aiProvider]}
              disabled={running !== null}
              required
            />
          </label>
          <div className="ai-model-picker">
            <label>
              <TooltipLabel
                text="Modello AI"
                description="Elenco normalizzato recuperato dal provider AI selezionato."
              />
              <select
                value={aiModel}
                onChange={(event) => setAiModel(event.target.value)}
                disabled={running !== null || aiModelsLoading || aiModels.length === 0}
              >
                <option value="">
                  {aiModelsLoading
                    ? 'Interrogazione Nodo AI…'
                    : aiModels.length > 0
                      ? 'Seleziona un modello'
                      : 'Modelli non caricati'}
                </option>
                {aiModels.map((model) => (
                  <option key={model} value={model}>{model}</option>
                ))}
              </select>
            </label>
            <button
              className="secondary-button"
              type="button"
              onClick={() => void loadAiModels()}
              disabled={running !== null || aiModelsLoading || !aiNodeUrl.trim()}
            >
              {aiModelsLoading ? 'Caricamento…' : 'Carica modelli'}
            </button>
          </div>
        </form>
      </div>

      <div className="panel ai-runner">
        <div className="panel-header">
          <div>
            <p className="eyebrow">NODO AI / ANALISI SEMANTICA</p>
            <h2>Estrazione semantica e scope granulari</h2>
          </div>
          <span className="runner-count">
            {aiCatalog.length > 0 ? `${aiCatalog.length} gruppi caricati` : 'Catalogo non caricato'}
          </span>
        </div>
        <form className="runner-form" onSubmit={(event) => event.preventDefault()}>
          <section className="ai-scope">
            <div className="ai-scope-header">
              <div>
                <p className="eyebrow">NODO AI / SCOPE</p>
                <strong>Esecuzione granulare</strong>
              </div>
              <button
                className="secondary-button"
                type="button"
                onClick={() => void loadAiCatalog()}
                disabled={running !== null || aiCatalogLoading || !repository}
                title="Scansiona localmente i sorgenti per costruire domini, moduli e conteggi; non chiama il Nodo AI."
              >
                {aiCatalogLoading ? 'Scansione struttura…' : 'Carica domini e moduli'}
              </button>
            </div>
            <div className="ai-scope-grid">
              <label>
                <TooltipLabel
                  text="Dominio"
                  description="Area principale ricavata dal primo livello del percorso sorgente, ad esempio ACC, DRFT o Web."
                />
                <select
                  value={aiDomain}
                  onChange={(event) => {
                    setAiDomain(event.target.value)
                    setAiModule('')
                    setAiSource('')
                    setAiMethod('')
                  }}
                  disabled={running !== null || aiCatalog.length === 0}
                >
                  <option value="">Tutti i domini</option>
                  {Array.from(new Set(aiCatalog.map((item) => item.domain))).sort()
                    .map((domain) => (
                      <option key={domain} value={domain}>{domain}</option>
                    ))}
                </select>
              </label>
              <label>
                <TooltipLabel
                  text="Modulo"
                  description="Sottoinsieme applicativo ricavato dai primi livelli del percorso del file sorgente."
                />
                <select
                  value={moduleSelectValue}
                  onChange={(event) => {
                    const selection = event.target.value.split('::')
                    if (selection.length === 3) {
                      setAiDomain(decodeURIComponent(selection[0]))
                      setAiModule(decodeURIComponent(selection[1]))
                      setAiSource(decodeURIComponent(selection[2]))
                    } else {
                      setAiModule(event.target.value)
                      setAiSource('')
                    }
                    setAiMethod('')
                  }}
                  disabled={running !== null || aiCatalog.length === 0}
                >
                  <option value="">Tutti i moduli</option>
                  {availableModules.map((item) => (
                    <option key={`module-${item.domain}-${item.module}`} value={item.module}>
                      {item.module} ({item.candidates} candidati)
                    </option>
                  ))}
                  {aiJavaSources.length > 0 && (
                    <optgroup label={`${aiDomain} / ${aiModule} — classi package EJB`}>
                      {aiJavaSources.map((source) => (
                          <option
                            key={`ejb-${source.domain}-${source.module}-${source.sourceFile}`}
                            value={`${encodeURIComponent(source.domain)}::${encodeURIComponent(source.module)}::${encodeURIComponent(source.sourceFile)}`}
                          >
                            {source.classes.join(', ')}
                          </option>
                      ))}
                    </optgroup>
                  )}
                </select>
              </label>
              <label>
                <TooltipLabel
                  text="Ragione triage"
                  description="Motivo per cui il metodo è selezionato: accesso DB2, complessità o annotazioni business."
                />
                <select
                  value={aiReason}
                  onChange={(event) => setAiReason(event.target.value)}
                  disabled={running !== null}
                >
                  <option value="">Qualsiasi</option>
                  {availableReasons.map((reason) => (
                    <option key={reason} value={reason}>{reason}</option>
                  ))}
                </select>
              </label>
              <label>
                <TooltipLabel
                  text="Package prefix"
                  description="Prefisso del package Java. Limita tutti i candidati alle classi che iniziano con questo valore."
                />
                <input
                  value={aiPackage}
                  onChange={(event) => setAiPackage(event.target.value)}
                  placeholder="it.elsag.rbs.draft"
                  disabled={running !== null}
                />
              </label>
              <label>
                <TooltipLabel
                  text="File sorgente esatto"
                  description="Percorso relativo completo di un singolo file Java da analizzare."
                />
                <input
                  list="ai-java-source-files"
                  value={aiSource}
                  onChange={(event) => {
                    const nextSource = event.target.value
                    setAiSource(nextSource)
                    const selectedSource = availableJavaSources.find(
                      (source) => source.sourceFile === nextSource
                    )
                    if (selectedSource) {
                      setAiDomain(selectedSource.domain)
                      setAiModule(selectedSource.module)
                      setAiMethod('')
                    }
                  }}
                  placeholder="DRFT/.../DraftIssueAction.java"
                  disabled={running !== null}
                />
                <datalist id="ai-java-source-files">
                  {availableJavaSources.map((source) => (
                    <option
                      key={source.sourceFile}
                      value={source.sourceFile}
                    >
                      {source.classes.join(', ')}
                    </option>
                  ))}
                </datalist>
              </label>
              <label>
                <TooltipLabel
                  text="Metodo esatto"
                  description="Nome del metodo da selezionare; insieme al file identifica l'unità di analisi."
                />
                <input
                  value={aiMethod}
                  onChange={(event) => setAiMethod(event.target.value)}
                  placeholder="execute"
                  disabled={running !== null}
                />
              </label>
              <label>
                <TooltipLabel
                  text="Offset"
                  description="Numero di candidati iniziali da saltare per eseguire lotti successivi in modo riprendibile."
                />
                <input
                  type="number"
                  min={0}
                  value={aiOffset}
                  onChange={(event) => setAiOffset(Number(event.target.value) || 0)}
                  disabled={running !== null}
                />
              </label>
              <label>
                <TooltipLabel
                  text="Candidati per lotto"
                  description="Numero massimo di metodi inviati in questa esecuzione; massimo ammesso 5000."
                />
                <input
                  type="number"
                  min={1}
                  max={5000}
                  value={aiLimit}
                  onChange={(event) => setAiLimit(Number(event.target.value) || 1)}
                  disabled={running !== null}
                />
              </label>
            </div>
            <button
              className="secondary-button"
              type="button"
              onClick={() => void loadAiCandidates(0)}
              disabled={running !== null || aiCatalogLoading || !repository}
              title="Mostra i singoli metodi che corrispondono ai filtri selezionati senza inviarli al modello AI."
            >
              Mostra candidati del filtro
            </button>
          </section>
          <div className="runner-help">
            L'estrazione semantica è indipendente dal Nodo 1 e analizza soltanto i
            metodi selezionati dallo scope. Domini e moduli restano disponibili
            per tutta la sessione browser dopo il primo caricamento.
          </div>
          <button
            className="run-button ai-button"
            type="button"
            disabled={running !== null || !aiModel || !repository}
            onClick={() => void executeSteps('ai')}
            title="Esegue solo i metodi AI selezionati dallo scope corrente; richiede Ollama, LM Studio o llama.cpp raggiungibile."
          >
            {running === 'ai' ? 'Nodo AI in esecuzione…' : 'Esegui estrazione semantica AI'}
          </button>
          {semanticJob?.active && (
            <div className="semantic-job-control">
              <div>
                <strong>{semanticJob.state}</strong>
                <span>
                  {formatSemanticProgress(semanticJob)}
                </span>
                <div
                  className="semantic-job-progress"
                  role="progressbar"
                  aria-label="Progresso analisi AI"
                  aria-valuemin={0}
                  aria-valuemax={100}
                  aria-valuenow={semanticJob.progressPercent ?? 0}
                >
                  <span style={{
                    width: `${semanticJob.progressPercent ?? 0}%`
                  }} />
                </div>
                <small>Job {semanticJob.id}</small>
              </div>
              <button
                className="cancel-button"
                type="button"
                onClick={() => void cancelSemanticJob()}
                disabled={semanticJob.state === 'CANCELLING'}
              >
                {semanticJob.state === 'CANCELLING'
                  ? 'Interruzione richiesta…'
                  : 'Interrompi estrazione AI'}
              </button>
            </div>
          )}
        </form>
      </div>
      {error && <div className="runner-error runner-error-wide">{error}</div>}

      {aiCandidatesLoaded && (
        <div className="panel semantic-candidates">
          <div className="panel-header">
            <div>
              <p className="eyebrow">AI CANDIDATES</p>
              <h2>Metodi eseguibili singolarmente</h2>
            </div>
            <span className="runner-count">{aiCandidates.length}</span>
          </div>
          <div className="candidate-filter-summary">
            <span>Dominio: {aiDomain || '*'}</span>
            <span>Modulo: {aiModule || '*'}</span>
            <span>Package: {aiPackage || '*'}</span>
            <span>Triage: {aiReason || '*'}</span>
            <span>File: {aiSource || '*'}</span>
            <span>Metodo: {aiMethod || '*'}</span>
          </div>
          <div className="table-wrap">
            <table>
              <thead>
                <tr>
                  <th><TooltipLabel text="Metodo" description="Nome del metodo Java e riga sorgente; identifica anche gli overload." /></th>
                  <th><TooltipLabel text="Classe" description="Tipo Java completamente qualificato che contiene il metodo candidato." /></th>
                  <th><TooltipLabel text="File" description="Percorso relativo del sorgente legacy e riga del metodo." /></th>
                  <th><TooltipLabel text="Triage" description="Criterio che ha incluso il metodo nel set inviabile al modello AI." /></th>
                  <th><TooltipLabel text="Complessità" description="Complessità ciclomatica statica approssimata del metodo." /></th>
                  <th />
                </tr>
              </thead>
              <tbody>
                {aiCandidates.map((candidate) => (
                  <tr key={`${candidate.sourceFile}:${candidate.methodName}:${candidate.line}`}>
                    <td>{candidate.methodName}:{candidate.line}</td>
                    <td>{candidate.declaringType}</td>
                    <td className="mono">{candidate.sourceFile}</td>
                    <td><span className="kind">{candidate.triageReason}</span></td>
                    <td>{candidate.cyclomaticComplexity}</td>
                    <td>
                      <button
                        className="secondary-button"
                        type="button"
                        disabled={running !== null}
                        onClick={() => void executeSteps('ai', {
                          domain: candidate.domain,
                          module: candidate.module,
                          sourceFile: candidate.sourceFile,
                          methodName: candidate.methodName,
                          line: candidate.line,
                          offset: 0,
                          limit: 1
                        })}
                      >
                        Esegui metodo
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
            {aiCandidates.length === 0 && (
              <p className="empty">
                Nessun metodo corrisponde ai filtri selezionati. Usa `*` o lascia
                vuoti dominio, modulo, package, file e metodo per indicare
                “qualsiasi”; riprova restringendo un filtro alla volta.
              </p>
            )}
          </div>
          <div className="semantic-pagination">
            <button
              type="button"
              disabled={aiCatalogLoading || aiCandidateOffset === 0}
              onClick={() => void loadAiCandidates(
                Math.max(0, aiCandidateOffset - 100)
              )}
            >
              ← Precedente
            </button>
            <span>Offset {aiCandidateOffset}</span>
            <button
              type="button"
              disabled={aiCatalogLoading || aiCandidates.length < 100}
              onClick={() => void loadAiCandidates(aiCandidateOffset + 100)}
            >
              Successiva →
            </button>
          </div>
        </div>
      )}

      <div className="panel runner-steps">
        <div className="panel-header">
          <div>
            <p className="eyebrow">SEQUENZE SEPARATE</p>
            <h2>Progresso</h2>
          </div>
        </div>
        <ol>
          {runs.map((run, index) => (
            <li className={`pipeline-step ${run.status}`} key={run.label}>
              <span className="pipeline-index">{index + 1}</span>
              <div>
                <strong>{run.label}</strong>
                {run.detail && <small>{run.detail}</small>}
              </div>
              <span
                className="pipeline-state"
                title={
                  run.status === 'pending' ? 'Pipeline non ancora avviata.'
                    : run.status === 'running' ? 'Pipeline attualmente in esecuzione.'
                      : run.status === 'completed' ? 'Pipeline terminata correttamente.'
                        : 'Pipeline terminata con errore; consultare il dettaglio.'
                }
              >
                {run.status}
              </span>
            </li>
          ))}
        </ol>
      </div>
    </section>
  )
}

function formatSemanticProgress(job: SemanticJob) {
  const processed = job.processed ?? 0
  const total = job.total ?? 0
  return total > 0
    ? `${processed} di ${total} analizzati dal LLM (${job.progressPercent ?? 0}%)`
    : 'Preparazione candidati…'
}

type SemanticResultItem = {
  promptKey: string
  modelName: string
  sourceFile: string
  declaringType: string
  methodName: string
  line: number
  triageReason: string
  status: string
  response: string
  timestamp: string
  domain: string
  module: string
  packageName: string
  scope: string
}

type SemanticResultsPage = {
  total: number
  offset: number
  limit: number
  items: SemanticResultItem[]
  scopes: Record<string, number>
  domains: string[]
  modules: string[]
  malformedLines?: number
}

function SemanticResults({ repository }: { repository: string }) {
  const [domain, setDomain] = useState('')
  const [moduleName, setModuleName] = useState('')
  const [packagePrefix, setPackagePrefix] = useState('')
  const [triageReason, setTriageReason] = useState('')
  const [status, setStatus] = useState('')
  const [sourceFile, setSourceFile] = useState('')
  const [methodName, setMethodName] = useState('')
  const [search, setSearch] = useState('')
  const [page, setPage] = useState(0)
  const [result, setResult] = useState<SemanticResultsPage>({
    total: 0, offset: 0, limit: 25, items: [], scopes: {},
    domains: [], modules: []
  })
  const [selected, setSelected] = useState<SemanticResultItem | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const requestId = useRef(0)

  async function load(nextPage = page, resetFilters = false) {
    if (!repository) return
    const currentRequest = ++requestId.current
    setLoading(true)
    setError('')
    const params = new URLSearchParams({
      repository,
      domain: resetFilters ? '' : domain,
      module: resetFilters ? '' : moduleName,
      packagePrefix: resetFilters ? '' : packagePrefix,
      triageReason: resetFilters ? '' : triageReason,
      sourceFile: resetFilters ? '' : sourceFile,
      methodName: resetFilters ? '' : methodName,
      status: resetFilters ? '' : status,
      q: resetFilters ? '' : search,
      offset: String(nextPage * 25),
      limit: '25',
      t: Date.now().toString()
    })
    try {
      const loaded = await getJson<SemanticResultsPage>(
        `/api/semantic-results?${params}`
      )
      if (currentRequest !== requestId.current) return
      setResult(loaded)
      setSelected((current) => current
        ? loaded.items.find((item) =>
          item.promptKey === current.promptKey) ?? loaded.items[0] ?? null
        : loaded.items[0] ?? null)
    } catch (caught) {
      if (currentRequest === requestId.current) {
        setError(caught instanceof Error
          ? caught.message
          : 'Unable to load semantic AI outputs')
      }
    } finally {
      if (currentRequest === requestId.current) setLoading(false)
    }
  }

  useEffect(() => {
    if (!repository) return
    setDomain('')
    setModuleName('')
    setPackagePrefix('')
    setTriageReason('')
    setStatus('')
    setSourceFile('')
    setMethodName('')
    setSearch('')
    setPage(0)
    setSelected(null)
    setResult({ total: 0, offset: 0, limit: 25, items: [], scopes: {}, domains: [], modules: [] })
    void load(0, true)
    return () => { requestId.current++ }
  }, [repository])

  const modules = result.modules.filter((value) =>
    !domain || value.startsWith(domain + '/')
  )
  const pages = Math.max(1, Math.ceil(result.total / result.limit))

  return (
    <section className="semantic-results">
      <div className="panel semantic-filters">
        <div className="panel-header">
          <div>
            <p className="eyebrow">NODO AI / OUTPUT</p>
            <h2>Naviga i risultati dell'estrazione semantica</h2>
          </div>
          <button
            className="secondary-button"
            type="button"
            disabled={loading}
            onClick={() => {
              setPage(0)
              void load(0)
            }}
          >
            Aggiorna
          </button>
        </div>
        <div className="semantic-filter-grid">
          <select
            aria-label="Repository output semantici"
            value={repository}
            disabled
          >
            <option value={repository}>{repository || 'Repository non selezionato'}</option>
          </select>
          <input
            className="search"
            value={search}
            onChange={(event) => setSearch(event.target.value)}
            placeholder="Cerca nella risposta AI..."
          />
          <select value={domain} onChange={(event) => {
            setDomain(event.target.value)
            setModuleName('')
          }}>
            <option value="">Tutti i domini</option>
            {result.domains.map((value) => (
              <option key={value} value={value}>{value}</option>
            ))}
          </select>
          <select value={moduleName} onChange={(event) => setModuleName(event.target.value)}>
            <option value="">Tutti i moduli</option>
            {modules.map((value) => (
              <option key={value} value={value}>{value}</option>
            ))}
          </select>
          <select value={triageReason} onChange={(event) => setTriageReason(event.target.value)}>
            <option value="">Tutte le ragioni triage</option>
            <option value="DB_ACCESS">DB_ACCESS</option>
            <option value="EJB_BUSINESS">EJB_BUSINESS</option>
            <option value="COMPLEXITY">COMPLEXITY</option>
            <option value="ANNOTATED_BUSINESS">ANNOTATED_BUSINESS</option>
            <option value="AI_RESULT">AI_RESULT legacy</option>
          </select>
          <select value={status} onChange={(event) => setStatus(event.target.value)}>
            <option value="">Tutti gli stati</option>
            <option value="SUCCEEDED">SUCCEEDED</option>
            <option value="FAILED">FAILED</option>
          </select>
          <input
            value={packagePrefix}
            onChange={(event) => setPackagePrefix(event.target.value)}
            placeholder="Package prefix"
          />
          <input
            value={sourceFile}
            onChange={(event) => setSourceFile(event.target.value)}
            placeholder="File sorgente"
          />
          <input
            value={methodName}
            onChange={(event) => setMethodName(event.target.value)}
            placeholder="Metodo"
          />
          <button
            className="run-button"
            type="button"
            disabled={loading}
            onClick={() => {
              setPage(0)
              void load(0)
            }}
          >
            {loading ? 'Caricamento…' : 'Applica filtri'}
          </button>
        </div>
        <div className="semantic-overview">
          <span>{result.total.toLocaleString()} risultati</span>
          <span>{Object.keys(result.scopes).length} file scope</span>
          <span>{result.domains.length} domini</span>
          <span>{result.modules.length} moduli</span>
          {!!result.malformedLines && (
            <span className="semantic-warning">
              {result.malformedLines} righe legacy non valide ignorate
            </span>
          )}
        </div>
        {error && <div className="runner-error">{error}</div>}
      </div>

      <div className="semantic-workspace">
        <div className="panel semantic-list">
          <div className="table-wrap">
            <table>
              <thead>
                <tr>
                  <th>Dominio / modulo</th>
                  <th>Metodo</th>
                  <th>Triage</th>
                  <th>Stato</th>
                  <th>Data</th>
                </tr>
              </thead>
              <tbody>
                {result.items.map((item) => (
                  <tr
                    key={item.promptKey}
                    className={selected?.promptKey === item.promptKey ? 'selected' : ''}
                    onClick={() => setSelected(item)}
                  >
                    <td>
                      <strong>{item.domain}</strong>
                      <small>{item.module}</small>
                    </td>
                    <td>
                      <strong>{item.methodName}:{item.line}</strong>
                      <small>{item.sourceFile}</small>
                    </td>
                    <td><span className="kind">{item.triageReason}</span></td>
                    <td><span className={`semantic-status ${item.status.toLowerCase()}`}>{item.status}</span></td>
                    <td>{new Date(item.timestamp).toLocaleString()}</td>
                  </tr>
                ))}
              </tbody>
            </table>
            {!loading && !error && result.items.length === 0 && (
              <p className="empty">
                Nessun output semantico. Esegui almeno un dominio, modulo o metodo
                dal Pipeline Runner.
              </p>
            )}
          </div>
          <div className="semantic-pagination">
            <button
              type="button"
              disabled={loading || page === 0}
              onClick={() => {
                const next = Math.max(0, page - 1)
                setPage(next)
                void load(next)
              }}
            >
              ← Precedente
            </button>
            <span>Pagina {page + 1} / {pages}</span>
            <button
              type="button"
              disabled={loading || page + 1 >= pages}
              onClick={() => {
                const next = page + 1
                setPage(next)
                void load(next)
              }}
            >
              Successiva →
            </button>
          </div>
        </div>
        <aside className="panel semantic-detail">
          <div className="panel-header">
            <div>
              <p className="eyebrow">AI EVIDENCE</p>
              <h2>{selected ? `${selected.methodName}:${selected.line}` : 'Seleziona un risultato'}</h2>
            </div>
          </div>
          {selected ? (
            <>
              <div className="semantic-citations">
                <span className="kind">{selected.triageReason}</span>
                <strong>{selected.declaringType}</strong>
                <small>{selected.sourceFile}:{selected.line}</small>
                <small>Dominio: {selected.domain} · Modulo: {selected.module}</small>
                <small>Scope: {selected.scope}</small>
                <small>Modello: {selected.modelName}</small>
              </div>
              <div className="semantic-response">
                {formatSemanticResponse(selected.response).map((section, index) => (
                  <section
                    className="semantic-response-section"
                    key={`${section.title}-${index}`}
                  >
                    <h3>{section.title}</h3>
                    <ul>
                      {section.items.map((item, itemIndex) => (
                        <li key={`${itemIndex}-${item}`}>{item}</li>
                      ))}
                    </ul>
                  </section>
                ))}
              </div>
            </>
          ) : (
            <p className="empty">Seleziona una riga per leggere la risposta completa.</p>
          )}
        </aside>
      </div>
    </section>
  )
}

type DddItem = {
  id: string
  dddKind: string
  name: string
  boundedContext: string
  description: string
  aggregates: string[]
  commands: string[]
  events: string[]
  evidenceRefs: string[]
  legacyLinks: string[]
}

type DddPage = {
  total: number
  items: DddItem[]
  domains: Record<string, number>
  kinds: Record<string, number>
  evidenceByDomain: Record<string, number>
  contracts: string[]
}

function ModernizationView({ repository }: { repository: string }) {
  const [domain, setDomain] = useState('')
  const [kind, setKind] = useState('')
  const [query, setQuery] = useState('')
  const [page, setPage] = useState(0)
  const [data, setData] = useState<DddPage>({
    total: 0, items: [], domains: {}, kinds: {},
    evidenceByDomain: {}, contracts: []
  })
  const [selected, setSelected] = useState<DddItem | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')

  async function load(nextPage = page, resetFilters = false) {
    setLoading(true)
    setError('')
    try {
      const params = new URLSearchParams({
        repository,
        domain: resetFilters ? '' : domain,
        kind: resetFilters ? '' : kind,
        q: resetFilters ? '' : query,
        offset: String(nextPage * 100),
        limit: '100'
      })
      const loaded = await getJson<DddPage>(
        `/api/modernization-outputs/ddd?${params}`
      )
      setData(loaded)
      setSelected(loaded.items[0] ?? null)
    } catch (caught) {
      setError(caught instanceof Error ? caught.message : 'Unable to load DDD output')
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => {
    setDomain('')
    setKind('')
    setQuery('')
    setPage(0)
    setSelected(null)
    void load(0, true)
  }, [repository])
  const pages = Math.max(1, Math.ceil(data.total / 100))

  return (
    <section className="modernization-view">
      <div className="panel modernization-filters">
        <div className="panel-header">
          <div><p className="eyebrow">TARGET DESIGN / DDD</p><h2>Modernization by domain</h2></div>
          <button className="secondary-button" disabled={loading} onClick={() => void load(0)}>Aggiorna</button>
        </div>
        <div className="modernization-metrics">
          {Object.entries(data.domains).map(([name, count]) => (
            <button key={name} className={domain === name ? 'active' : ''} onClick={() => {
              setDomain(name); setPage(0); void load(0)
            }}>
              <strong>{name}</strong>
              <span>{count} artefatti · {data.evidenceByDomain[name] ?? 0} evidenze</span>
            </button>
          ))}
        </div>
        <div className="modernization-search">
          <select value={kind} onChange={(event) => setKind(event.target.value)}>
            <option value="">Tutti i tipi</option>
            {Object.keys(data.kinds).sort().map((value) => (
              <option key={value} value={value}>{value} ({data.kinds[value]})</option>
            ))}
          </select>
          <input className="search" value={query} onChange={(event) => setQuery(event.target.value)} placeholder="Cerca servizio, processo, aggregate..." />
          <button className="run-button" onClick={() => { setPage(0); void load(0) }}>Filtra</button>
        </div>
        {error && <div className="runner-error">{error}</div>}
      </div>

      <div className="modernization-workspace">
        <div className="panel modernization-catalog">
          <div className="panel-header">
            <div><p className="eyebrow">ARTIFACTS</p><h2>{data.total.toLocaleString()} risultati</h2></div>
          </div>
          <div className="modernization-cards">
            {data.items.map((item) => (
              <button
                key={item.id}
                className={`modernization-card ${selected?.id === item.id ? 'selected' : ''}`}
                onClick={() => setSelected(item)}
              >
                <span className="kind">{item.dddKind}</span>
                <strong>{item.name}</strong>
                <small>{item.description}</small>
                <b>{item.boundedContext}</b>
              </button>
            ))}
          </div>
          <div className="semantic-pagination">
            <button disabled={loading || page === 0} onClick={() => { const next = page - 1; setPage(next); void load(next) }}>← Precedente</button>
            <span>Pagina {page + 1} / {pages}</span>
            <button disabled={loading || page + 1 >= pages} onClick={() => { const next = page + 1; setPage(next); void load(next) }}>Successiva →</button>
          </div>
        </div>
        <aside className="panel modernization-detail">
          <p className="eyebrow">ANALYST VIEW</p>
          <h2>{selected?.name || 'Seleziona un artefatto'}</h2>
          {selected && (
            <>
              <div className="modernization-section">
                <span>Dominio</span><strong>{selected.boundedContext}</strong>
              </div>
              <div className="modernization-section">
                <span>Tipo</span><strong>{selected.dddKind}</strong>
              </div>
              <div className="modernization-section">
                <span>Interpretazione</span><p>{selected.description}</p>
              </div>
              <AnalystList title="Aggregati" values={selected.aggregates} />
              <AnalystList title="Command" values={selected.commands} />
              <AnalystList title="Eventi dominio" values={selected.events} />
              <AnalystList title="Evidenze legacy" values={selected.evidenceRefs} />
              <AnalystList title="Link tecnologici" values={selected.legacyLinks} />
            </>
          )}
        </aside>
      </div>
    </section>
  )
}

function AnalystList({ title, values }: { title: string, values: string[] }) {
  const cleaned = values.filter(Boolean)
  if (cleaned.length === 0) return null
  return (
    <div className="modernization-section">
      <span>{title}</span>
      <ul>{cleaned.map((value, index) => <li key={`${value}-${index}`}>{value}</li>)}</ul>
    </div>
  )
}

type DocumentationItem = {
  path: string
  name: string
  category: string
  format: string
  sizeBytes: number
}

type DocumentationPage = {
  total: number
  items: DocumentationItem[]
  categories: Record<string, number>
}

function DocumentationView({ repository }: { repository: string }) {
  const [category, setCategory] = useState('')
  const [query, setQuery] = useState('')
  const [data, setData] = useState<DocumentationPage>({
    total: 0, items: [], categories: {}
  })
  const [selected, setSelected] = useState<DocumentationItem | null>(null)
  const [content, setContent] = useState('')
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')

  async function load(resetFilters = false) {
    setLoading(true)
    setError('')
    try {
      const params = new URLSearchParams({
        repository,
        category: resetFilters ? '' : category,
        q: resetFilters ? '' : query,
        t: Date.now().toString()
      })
      const loaded = await getJson<DocumentationPage>(
        `/api/modernization-outputs/documentation?${params}`
      )
      setData(loaded)
      if (loaded.items.length > 0) await openDocument(loaded.items[0])
      else { setSelected(null); setContent('') }
    } catch (caught) {
      setError(caught instanceof Error ? caught.message : 'Unable to load documentation')
    } finally {
      setLoading(false)
    }
  }

  async function openDocument(item: DocumentationItem) {
    setSelected(item)
    setContent('')
    const params = new URLSearchParams({ repository, path: item.path })
    try {
      const result = await getJson<{ content: string }>(
        `/api/modernization-outputs/documentation/content?${params}`
      )
      setContent(result.content)
    } catch (caught) {
      setError(caught instanceof Error ? caught.message : 'Unable to load document')
    }
  }

  useEffect(() => {
    setCategory('')
    setQuery('')
    setSelected(null)
    setContent('')
    void load(true)
  }, [repository])

  return (
    <section className="documentation-view">
      <div className="panel">
        <div className="panel-header">
          <div><p className="eyebrow">GENERATED DOCUMENTATION</p><h2>Documentation by topic</h2></div>
          <button className="secondary-button" disabled={loading} onClick={() => void load()}>Aggiorna</button>
        </div>
        <div className="documentation-filters">
          <select value={category} onChange={(event) => setCategory(event.target.value)}>
            <option value="">Tutte le categorie</option>
            {Object.entries(data.categories).map(([name, count]) => (
              <option key={name} value={name}>{name} ({count})</option>
            ))}
          </select>
          <input className="search" value={query} onChange={(event) => setQuery(event.target.value)} placeholder="Cerca documento..." />
          <button className="run-button" onClick={() => void load()}>Filtra</button>
        </div>
        {error && <div className="runner-error">{error}</div>}
      </div>
      <div className="documentation-workspace">
        <aside className="panel documentation-index">
          {Object.entries(groupDocuments(data.items)).map(([name, items]) => (
            <section key={name}>
              <p className="eyebrow">{name}</p>
              {items.map((item) => (
                <button
                  key={item.path}
                  className={selected?.path === item.path ? 'active' : ''}
                  onClick={() => void openDocument(item)}
                >
                  <strong>{item.name}</strong>
                  <small>{item.format.toUpperCase()} · {formatBytes(item.sizeBytes)}</small>
                </button>
              ))}
            </section>
          ))}
        </aside>
        <article className="panel documentation-preview">
          <div className="panel-header">
            <div>
              <p className="eyebrow">{selected?.category || 'DOCUMENT'}</p>
              <h2>{selected?.name || 'Seleziona un documento'}</h2>
            </div>
          </div>
          {selected?.format === 'md' || selected?.format === 'adoc'
            ? <pre className="document-text">{content}</pre>
            : <pre className="document-code">{content}</pre>}
        </article>
      </div>
    </section>
  )
}

function groupDocuments(items: DocumentationItem[]) {
  return items.reduce<Record<string, DocumentationItem[]>>((groups, item) => {
    ;(groups[item.category] ??= []).push(item)
    return groups
  }, {})
}

function RagChat({ repository }: { repository: string }) {
  const [query, setQuery] = useState('')
  const [messages, setMessages] = useState<Array<{ role: 'user' | 'assistant'; text: string }>>([])
  const [citations, setCitations] = useState<RagCitation[]>([])
  const [results, setResults] = useState<string[]>([])
  const [score, setScore] = useState(0)
  const [searching, setSearching] = useState(false)
  const [searchMessage, setSearchMessage] = useState('')
  const [lastRagQuery, setLastRagQuery] = useState('')
  const [ragOffset, setRagOffset] = useState(0)
  const [ragTotal, setRagTotal] = useState(0)
  const [loadingMore, setLoadingMore] = useState(false)

  async function submit(event: FormEvent) {
    event.preventDefault()
    if (!query.trim() || searching) return
    const prompt = query.trim()
    setSearching(true)
    setSearchMessage(`Ricerca delle evidenze per “${prompt}”…`)
    setLastRagQuery(prompt)
    setRagOffset(0)
    setCitations([])
    setResults([])
    setScore(0)
    setMessages((current) => [...current, { role: 'user', text: prompt }])
    setQuery('')
    try {
      const response = await fetch('/api/rag/query', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ query: prompt, repository, limit: 5, offset: 0 })
      })
      if (!response.ok) throw new Error(`RAG request failed: ${response.status}`)
      const result = await response.json() as RagResponse
      setMessages((current) => [...current, { role: 'assistant', text: result.answer }])
      setCitations(result.citations)
      setResults(result.matchedFacts)
      setScore(result.score)
      setRagOffset(result.offset + result.matchedFacts.length)
      setRagTotal(result.total)
      setSearchMessage(result.matchedFacts.length > 0
        ? `${result.matchedFacts.length} top evidenze mostrate su ${result.total}.`
        : 'Nessuna evidenza trovata.')
    } catch (caught) {
      const text = caught instanceof Error ? caught.message : 'RAG unavailable'
      setMessages((current) => [...current, { role: 'assistant', text }])
      setCitations([])
      setResults([])
      setScore(0)
      setSearchMessage('Ricerca non completata.')
    } finally {
      setSearching(false)
    }
  }

  async function loadMoreResults() {
    if (!lastRagQuery || searching || loadingMore || ragOffset >= ragTotal) return
    setLoadingMore(true)
    try {
      const response = await fetch('/api/rag/query', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          query: lastRagQuery,
          repository,
          limit: 5,
          offset: ragOffset
        })
      })
      if (!response.ok) throw new Error(`RAG request failed: ${response.status}`)
      const result = await response.json() as RagResponse
      setResults((current) => [...current, ...result.matchedFacts])
      setCitations((current) => [...current, ...result.citations])
      setRagOffset(result.offset + result.matchedFacts.length)
      setRagTotal(result.total)
      setScore((current) => current + result.score)
      setSearchMessage(
        `${Math.min(ragOffset + result.matchedFacts.length, result.total)} evidenze mostrate su ${result.total}.`
      )
    } catch (caught) {
      setSearchMessage(caught instanceof Error
        ? caught.message
        : 'Impossibile caricare altri risultati')
    } finally {
      setLoadingMore(false)
    }
  }

  return (
    <section className="chat-layout">
      <div className="panel chat-panel">
        <div className="panel-header">
          <div><p className="eyebrow">OFFLINE RAG</p><h2>Natural Language Discovery</h2></div>
        </div>
        <div className="messages">
          {messages.map((message, index) => (
            <div className={`message ${message.role}`} key={index}>{message.text}</div>
          ))}
          {messages.length === 0 && <p className="empty">Ask about business rules, DB2 lineage or end-to-end flows.</p>}
        </div>
        <form className="chat-form" onSubmit={submit}>
          <input
            value={query}
            onChange={(event) => setQuery(event.target.value)}
            placeholder="Ask about the legacy system..."
            disabled={searching}
          />
          <button type="submit" disabled={searching}>
            {searching ? 'Ricerca…' : 'Ask'}
          </button>
        </form>
      </div>
      <aside className="panel citations">
        <p className="eyebrow">SEARCH EVIDENCE</p>
        <h2>{searching ? 'Ricerca in corso…' : `Risultati ${results.length > 0 ? `(${results.length})` : ''}`}</h2>
        {searchMessage && (
          <div className={`rag-search-status ${searching ? 'searching' : ''}`}>
            {searching && <span className="rag-spinner" aria-hidden="true" />}
            {searchMessage}
          </div>
        )}
        {results.length > 0 && (
          <div className="rag-results">
            {results.map((fact, index) => (
              <details key={index} open={index === 0}>
                <summary>Match {index + 1}</summary>
                <pre>{fact}</pre>
              </details>
            ))}
            <small className="rag-score">Score: {score.toLocaleString()}</small>
            {ragOffset < ragTotal && (
              <button
                className="rag-more-button"
                type="button"
                disabled={loadingMore || searching}
                onClick={() => void loadMoreResults()}
              >
                {loadingMore
                  ? 'Caricamento…'
                  : `Mostra altri ${Math.min(5, ragTotal - ragOffset)} risultati`}
              </button>
            )}
          </div>
        )}
        <p className="eyebrow citations-heading">MANDATORY SOURCES</p>
        <h3>Citazioni</h3>
        {citations.map((citation, index) => (
          <article key={index}>
            {citation.sourceFile && <strong>{citation.sourceFile}</strong>}
            {citation.javaType && <span>{citation.javaType}.{citation.javaMethod}</span>}
            {citation.line && <small>Line {citation.line}</small>}
            {citation.db2Object && <span>DB2: {citation.db2Object}</span>}
            {citation.businessRuleId && <span>Rule: {citation.businessRuleId}</span>}
          </article>
        ))}
        {citations.length === 0 && <p className="empty">No sources selected.</p>}
      </aside>
    </section>
  )
}

export default App
