import { FormEvent, useEffect, useMemo, useState } from 'react'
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
  ejbBean?: string
  springBean?: string
  daoMethod?: string
  transactionInfo?: string
  artifact?: string
  raw?: string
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
  const [view, setView] = useState<View>('dashboard')
  const [facts, setFacts] = useState<Fact[]>([])
  const [stats, setStats] = useState<Record<string, number>>({})
  const [error, setError] = useState('')

  useEffect(() => {
    Promise.all([
      getJson<Fact[]>('/api/pipeline/facts?limit=500'),
      getJson<{ facts: Record<string, number> }>('/api/pipeline/stats')
    ]).then(([pipelineFacts, pipelineStats]) => {
      setFacts(pipelineFacts)
      setStats(pipelineStats.facts ?? {})
    }).catch((caught: unknown) => {
      setError(caught instanceof Error ? caught.message : 'Unable to load pipeline facts')
    })
  }, [])

  const factCount = facts.length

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
              onClick={() => setView(item.id)}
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
          <div className="status"><span /> Pipeline offline ready</div>
        </header>

        {error && <div className="error-banner">{error}</div>}

        {view === 'dashboard' && (
          <Dashboard facts={facts} stats={stats} factCount={factCount} />
        )}
        {view === 'source' && <SourceExplorer facts={facts} />}
        {view === 'graph' && <KnowledgeGraph />}
        {view === 'flows' && <FlowViewer />}
        {view === 'rules' && <BusinessRules facts={facts} />}
        {view === 'db2' && <Db2Lineage facts={facts} />}
        {view === 'ejb' && <EjbCatalog />}
        {view === 'analysis' && <PipelineRunner />}
        {view === 'semantic' && <SemanticResults />}
        {view === 'chat' && <RagChat />}
      </main>
    </div>
  )
}

function Dashboard({ facts, stats, factCount }: {
  facts: Fact[]
  stats: Record<string, number>
  factCount: number
}) {
  const kinds = Object.entries(stats).sort((a, b) => b[1] - a[1]).slice(0, 8)
  const files = new Set(facts.map((fact) => fact.sourceFile).filter(Boolean)).size
  return (
    <div className="content-grid">
      <section className="metric-grid">
        <Metric label="Indexed facts" value={factCount} accent="cyan" />
        <Metric label="Source evidence" value={files} accent="amber" />
        <Metric label="Fact types" value={kinds.length} accent="violet" />
        <Metric label="Pipeline status" value="Active" accent="green" />
      </section>

      <section className="panel wide">
        <div className="panel-header">
          <div><p className="eyebrow">PIPELINE COVERAGE</p><h2>Discovery inventory</h2></div>
        </div>
        <div className="bars">
          {kinds.map(([kind, count]) => (
            <div className="bar-row" key={kind}>
              <span>{kind.replaceAll('_', ' ')}</span>
              <div className="bar-track"><div style={{ width: `${Math.max(8, count * 8)}%` }} /></div>
              <strong>{count}</strong>
            </div>
          ))}
          {kinds.length === 0 && <p className="empty">No pipeline JSONL loaded.</p>}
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

function SourceExplorer({ facts }: { facts: Fact[] }) {
  const [search, setSearch] = useState('')
  const filtered = useMemo(() => facts.filter((fact) =>
    JSON.stringify(fact).toLowerCase().includes(search.toLowerCase())
  ), [facts, search])
  return (
    <section className="panel">
      <div className="panel-header">
        <div><p className="eyebrow">SOURCE INVENTORY</p><h2>Evidence Explorer</h2></div>
        <input className="search" value={search} onChange={(event) => setSearch(event.target.value)} placeholder="Search source evidence..." />
      </div>
      <div className="table-wrap">
        <table>
          <thead><tr><th>Kind</th><th>Name</th><th>Source</th><th>Operation</th></tr></thead>
          <tbody>
            {filtered.slice(0, 300).map((fact, index) => (
              <tr key={`${fact.kind}-${index}`}><td><span className="kind">{fact.kind}</span></td><td>{fact.name || '-'}</td><td>{fact.sourceFile || '-'}</td><td>{fact.operation || '-'}</td></tr>
            ))}
          </tbody>
        </table>
      </div>
    </section>
  )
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
    default:
      return className(node.key)
  }
}

function KnowledgeGraph() {
  const [query, setQuery] = useState('')
  const [label, setLabel] = useState('StrutsAction')
  const [summary, setSummary] = useState<GraphSummary | null>(null)
  const [graph, setGraph] = useState<GraphResult>({ nodes: [], relationships: [] })
  const [selected, setSelected] = useState<GraphNodeView | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [layer, setLayer] = useState<GraphLayer>('architecture')
  const [showRelationLabels, setShowRelationLabels] = useState(false)

  const defaultLabel = (nextLayer: GraphLayer) => {
    if (nextLayer === 'architecture') return 'StrutsAction'
    if (nextLayer === 'flows') return 'EndToEndFlow'
    if (nextLayer === 'code') return 'Class'
    if (nextLayer === 'data') return 'DB2Table'
    return label
  }

  async function explore(search = query) {
    setLoading(true)
    setError('')
    try {
      const params = new URLSearchParams({
        q: search,
        label,
        limit: layer === 'focus' ? '24' : '12',
        t: Date.now().toString()
      })
      const result = await getJson<GraphResult>(`/phase4/graph/explore?${params}`)
      setGraph(result)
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
        q: '',
        label: nextLabel,
        limit: '12',
        t: Date.now().toString()
      })
      setGraph(await getJson<GraphResult>(`/phase4/graph/explore?${params}`))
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
      getJson<GraphSummary>('/phase4/graph/summary'),
      getJson<GraphResult>('/phase4/graph/explore?label=StrutsAction&limit=12')
    ]).then(([graphSummary, initialGraph]) => {
      setSummary(graphSummary)
      setGraph(initialGraph)
    }).catch((caught: unknown) => {
      setError(caught instanceof Error ? caught.message : 'Unable to load knowledge graph')
    }).finally(() => setLoading(false))
  }, [])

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
        ? ['EndToEndFlow', 'StrutsAction', 'Method', 'DB2Table']
        : layer === 'code'
          ? ['Package', 'Class', 'Method', 'SourceEvidence']
          : ['DB2Table', 'Method', 'EndToEndFlow', 'Class']
    const index = preferred.indexOf(node.label)
    return index < 0 ? 10 : index
  }

  const nodes: Node[] = prioritizedNodes.map((node, index) => {
    const column = index % 6
    const row = Math.floor(index / 6)
    const focused = selected?.id === node.id
    const position = focused
      ? { x: 480, y: 280 }
      : selected
        ? radialPosition(index, prioritizedNodes.length, 420, 235)
        : { x: column * 260, y: row * 180 }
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
          : node.label === 'StrutsAction' ? '#173b54'
            : node.label === 'EjbBean' || node.label === 'SpringBean' ? '#263052'
              : '#10283d',
        color: '#eaf7fb',
        border: node.label === 'EndToEndFlow' ? '2px solid #55c895'
          : '1px solid #20c4d8',
        borderRadius: 8,
        padding: 10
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
          void explore()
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
        {error && <div className="runner-error">{error}</div>}
      </div>
      <div className="knowledge-workspace">
        <div className="graph-panel">
          <ReactFlow
            nodes={nodes}
            edges={edges}
            fitView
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
      'EXECUTES_METHOD', 'PART_OF_FLOW', 'ACCESSES_DB2'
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
    x: 480 + Math.cos(angle) * radiusX,
    y: 280 + Math.sin(angle) * radiusY
  }
}

function FlowViewer() {
  const [flows, setFlows] = useState<Fact[]>([])
  const [loading, setLoading] = useState(true)
  const [loadError, setLoadError] = useState('')

  const loadFlows = () => {
    setLoading(true)
    setLoadError('')
    return getJson<Fact[]>(`/api/pipeline/facts?kind=E2E_FLOW&limit=5000&t=${Date.now()}`)
      .then(setFlows)
      .catch((caught: unknown) => {
        setLoadError(caught instanceof Error
          ? caught.message
          : 'Unable to load end-to-end flows')
      })
      .finally(() => setLoading(false))
  }

  useEffect(() => {
    void loadFlows()
  }, [])

  return (
    <section className="panel">
      <div className="panel-header">
        <div><p className="eyebrow">VERTICAL FLOW</p><h2>E2E correlations</h2></div>
        <div className="panel-actions">
          <span className="runner-count">{loading ? 'Loading…' : flows.length}</span>
          <button
            className="secondary-button"
            type="button"
            onClick={() => void loadFlows()}
            disabled={loading}
          >
            Aggiorna
          </button>
        </div>
      </div>
      {loadError && <div className="runner-error">{loadError}</div>}
      {flows.map((flow, index) => (
        <div className="flow-card" key={index}>
          <span title={flow.actionType}>{flow.strutsAction || 'Unresolved action'}</span>
          <b>→</b>
          <span>{flow.ejbBean || flow.springBean || 'Unresolved service'}</span>
          <b>→</b>
          <span>{flow.daoMethod || 'Unresolved DAO'}</span>
          <b>→</b>
          <span>{flow.physicalObject || 'Unresolved DB2'}</span>
          <small>
            {flow.actionType || 'Action type unresolved'}
            {flow.transactionInfo ? ` · ${flow.transactionInfo}` : ''}
          </small>
        </div>
      ))}
      {!loading && flows.length === 0 && !loadError && (
        <p className="empty">Nessun E2E_FLOW trovato. Eseguire la pipeline End-to-end flows.</p>
      )}
    </section>
  )
}

function BusinessRules({ facts }: { facts: Fact[] }) {
  return <FilteredTable facts={facts} kind="BUSINESS_RULE" title="Business Rule Catalog" />
}

function Db2Lineage({ facts: _facts }: { facts: Fact[] }) {
  const [rows, setRows] = useState<Fact[]>([])
  const [loading, setLoading] = useState(true)
  const [loadError, setLoadError] = useState('')

  const loadRows = () => {
    setLoading(true)
    setLoadError('')
    return getJson<Fact[]>(`/api/pipeline/facts?kind=DB2_QUERY&limit=5000&t=${Date.now()}`)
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
  }, [])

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

function EjbCatalog() {
  const [beans, setBeans] = useState<Fact[]>([])
  const [loading, setLoading] = useState(true)
  const [loadError, setLoadError] = useState('')

  useEffect(() => {
    Promise.all([
      getJson<Fact[]>('/api/pipeline/facts?kind=EJB_BEAN&limit=500'),
      getJson<Fact[]>('/api/pipeline/facts?kind=EJB_BINDING&limit=500')
    ]).then(([annotated, descriptors]) => {
      setBeans([...annotated, ...descriptors])
    }).catch((caught: unknown) => {
      setLoadError(caught instanceof Error ? caught.message : 'Unable to load EJB facts')
    }).finally(() => setLoading(false))
  }, [])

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

type SemanticDomain = {
  domain: string
  module: string
  candidates: number
  triageReasons: Record<string, number>
  packages: string[]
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

function PipelineRunner() {
  const [repository, setRepository] = useState('/input/legacy-app')
  const [output, setOutput] = useState('/app/rag-output')
  const [aiNodeUrl, setAiNodeUrl] = useState('http://host.docker.internal:11434')
  const [aiCatalog, setAiCatalog] = useState<SemanticDomain[]>([])
  const [aiCandidates, setAiCandidates] = useState<SemanticCandidate[]>([])
  const [aiCatalogLoading, setAiCatalogLoading] = useState(false)
  const [aiDomain, setAiDomain] = useState('')
  const [aiModule, setAiModule] = useState('')
  const [aiPackage, setAiPackage] = useState('')
  const [aiReason, setAiReason] = useState('')
  const [aiSource, setAiSource] = useState('')
  const [aiMethod, setAiMethod] = useState('')
  const [aiOffset, setAiOffset] = useState(0)
  const [aiLimit, setAiLimit] = useState(100)
  const [runs, setRuns] = useState<PipelineRun[]>(
    pipelineSteps.map((step) => ({ label: step.label, status: 'pending' }))
  )
  const [running, setRunning] = useState<'node1' | 'ai' | null>(null)
  const [error, setError] = useState('')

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
      if (value) scope.set(key, value)
    })
    return scope
  }

  async function executeSteps(
      mode: 'node1' | 'ai',
      scopeOverrides: SemanticScopeInput = {}) {
    if (!repository.trim() || !output.trim()) {
      setError('Inserire il percorso del repository e della directory output.')
      return
    }

    setError('')
    setRunning(mode)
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
          mode === 'ai' ? semanticScope(scopeOverrides) : undefined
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

  const completed = runs.filter((run) => run.status === 'completed').length
  const availableModules = aiCatalog.filter((item) =>
    !aiDomain || item.domain === aiDomain
  )
  const availableReasons = Array.from(new Set(
    availableModules.flatMap((item) => Object.keys(item.triageReasons))
  )).sort()

  async function loadAiCatalog() {
    setAiCatalogLoading(true)
    setError('')
    try {
      const params = new URLSearchParams({ repository: repository.trim() })
      setAiCatalog(await getJson<SemanticDomain[]>(`/api/pipelines/semantic-domains?${params}`))
      setAiCandidates([])
    } catch (caught) {
      setError(caught instanceof Error ? caught.message : 'Unable to load semantic catalog')
    } finally {
      setAiCatalogLoading(false)
    }
  }

  async function loadAiCandidates() {
    setAiCatalogLoading(true)
    setError('')
    try {
      const params = semanticScope({ limit: Math.min(aiLimit, 500), offset: 0 })
      params.set('repository', repository.trim())
      setAiCandidates(await getJson<SemanticCandidate[]>(
        `/api/pipelines/semantic-candidates?${params}`
      ))
    } catch (caught) {
      setError(caught instanceof Error ? caught.message : 'Unable to load semantic candidates')
    } finally {
      setAiCatalogLoading(false)
    }
  }

  return (
    <section className="pipeline-runner">
      <div className="panel">
        <div className="panel-header">
          <div>
            <p className="eyebrow">OFFLINE SOURCE ANALYSIS</p>
            <h2>Avvia le pipeline sul repository legacy</h2>
          </div>
          <span className="runner-count">{completed}/{pipelineSteps.length}</span>
        </div>
        <form className="runner-form" onSubmit={(event) => event.preventDefault()}>
          <label>
            <TooltipLabel
              text="Percorso repository visibile dal backend"
              description="Percorso assoluto letto dal processo Java. In Docker è normalmente /input/legacy-app."
            />
            <input
              value={repository}
              onChange={(event) => setRepository(event.target.value)}
              placeholder="/input/legacy-app oppure C:\legacy\app"
              disabled={running !== null}
              required
            />
          </label>
          <label>
            <TooltipLabel
              text="Directory output visibile dal backend"
              description="Directory in cui vengono scritti JSONL, checkpoint, grafi e documentazione."
            />
            <input
              value={output}
              onChange={(event) => setOutput(event.target.value)}
              placeholder="/app/rag-output oppure C:\Reverse-Code\analysis-output"
              disabled={running !== null}
              required
            />
          </label>
          <label>
            <TooltipLabel
              text="URL Nodo AI"
              description="Endpoint Ollama o llama.cpp. Da container usare host.docker.internal per un servizio sull'host."
            />
            <input
              value={aiNodeUrl}
              onChange={(event) => setAiNodeUrl(event.target.value)}
              placeholder="http://host.docker.internal:11434"
              disabled={running !== null}
              required
            />
          </label>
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
                disabled={running !== null || aiCatalogLoading}
                title="Scansiona localmente i sorgenti per costruire domini, moduli e conteggi; non chiama il Nodo AI."
              >
                {aiCatalogLoading ? 'Scansione candidati…' : 'Carica domini e moduli'}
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
                  value={aiModule}
                  onChange={(event) => setAiModule(event.target.value)}
                  disabled={running !== null || aiCatalog.length === 0}
                >
                  <option value="">Tutti i moduli</option>
                  {availableModules.map((item) => (
                    <option key={item.module} value={item.module}>
                      {item.module} ({item.candidates})
                    </option>
                  ))}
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
                  value={aiSource}
                  onChange={(event) => setAiSource(event.target.value)}
                  placeholder="DRFT/.../DraftIssueAction.java"
                  disabled={running !== null}
                />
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
              onClick={() => void loadAiCandidates()}
              disabled={running !== null || aiCatalogLoading}
              title="Mostra i singoli metodi che corrispondono ai filtri selezionati senza inviarli al modello AI."
            >
              Mostra candidati del filtro
            </button>
          </section>
          <div className="runner-help">
            Nodo 1 esegue inventario, parser, grafo e documentazione senza il Nodo AI.
            L'estrazione semantica è indipendente e usa il secondo pulsante.
            Con Docker usare host.docker.internal per Ollama locale; localhost punta al container.
            Su Docker i percorsi predefiniti sono `/input/legacy-app` e `/app/rag-output`.
          </div>
          <div className="runner-actions">
            <button
              className="run-button"
              type="button"
              disabled={running !== null}
              onClick={() => void executeSteps('node1')}
              title="Esegue inventario, parser, DB2, call graph, E2E, Neo4j e documentazione senza chiamare il Nodo AI."
            >
              {running === 'node1' ? 'Nodo 1 in esecuzione…' : 'Esegui pipeline Nodo 1'}
            </button>
            <button
              className="run-button ai-button"
              type="button"
              disabled={running !== null}
              onClick={() => void executeSteps('ai')}
              title="Esegue solo i metodi AI selezionati dallo scope corrente; richiede Ollama o llama.cpp raggiungibile."
            >
              {running === 'ai' ? 'Nodo AI in esecuzione…' : 'Esegui estrazione semantica AI'}
            </button>
          </div>
        </form>
        {error && <div className="runner-error">{error}</div>}
      </div>

      {aiCandidates.length > 0 && (
        <div className="panel semantic-candidates">
          <div className="panel-header">
            <div>
              <p className="eyebrow">AI CANDIDATES</p>
              <h2>Metodi eseguibili singolarmente</h2>
            </div>
            <span className="runner-count">{aiCandidates.length}</span>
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
}

function SemanticResults() {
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

  async function load(nextPage = page) {
    setLoading(true)
    setError('')
    const params = new URLSearchParams({
      domain,
      module: moduleName,
      packagePrefix,
      triageReason,
      sourceFile,
      methodName,
      status,
      q: search,
      offset: String(nextPage * 25),
      limit: '25',
      t: Date.now().toString()
    })
    try {
      const loaded = await getJson<SemanticResultsPage>(
        `/api/semantic-results?${params}`
      )
      setResult(loaded)
      setSelected((current) => current
        ? loaded.items.find((item) =>
          item.promptKey === current.promptKey) ?? loaded.items[0] ?? null
        : loaded.items[0] ?? null)
    } catch (caught) {
      setError(caught instanceof Error
        ? caught.message
        : 'Unable to load semantic AI outputs')
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => {
    void load(0)
  }, [])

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
            {!loading && result.items.length === 0 && (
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
              <pre className="semantic-response">{selected.response}</pre>
            </>
          ) : (
            <p className="empty">Seleziona una riga per leggere la risposta completa.</p>
          )}
        </aside>
      </div>
    </section>
  )
}

function RagChat() {
  const [query, setQuery] = useState('')
  const [messages, setMessages] = useState<Array<{ role: 'user' | 'assistant'; text: string }>>([])
  const [citations, setCitations] = useState<RagCitation[]>([])

  async function submit(event: FormEvent) {
    event.preventDefault()
    if (!query.trim()) return
    const prompt = query.trim()
    setMessages((current) => [...current, { role: 'user', text: prompt }])
    setQuery('')
    try {
      const response = await fetch('/api/rag/query', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ query: prompt, limit: 5 })
      })
      if (!response.ok) throw new Error(`RAG request failed: ${response.status}`)
      const result = await response.json() as RagResponse
      setMessages((current) => [...current, { role: 'assistant', text: result.answer }])
      setCitations(result.citations)
    } catch (caught) {
      const text = caught instanceof Error ? caught.message : 'RAG unavailable'
      setMessages((current) => [...current, { role: 'assistant', text }])
      setCitations([])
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
          <input value={query} onChange={(event) => setQuery(event.target.value)} placeholder="Ask about the legacy system..." />
          <button type="submit">Ask</button>
        </form>
      </div>
      <aside className="panel citations">
        <p className="eyebrow">MANDATORY SOURCES</p>
        <h2>Citations</h2>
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
