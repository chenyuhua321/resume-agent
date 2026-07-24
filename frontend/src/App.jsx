import { useEffect, useRef, useState } from 'react'
import ResumeWorkspace from './ResumeWorkspace'

export default function App() {
  const [session, setSession] = useState(null)
  const [input, setInput] = useState('')
  const [busy, setBusy] = useState(false)
  const [streaming, setStreaming] = useState('')
  const [status, setStatus] = useState('')
  const [dragOver, setDragOver] = useState(false)
  const [error, setError] = useState('')
  const [menuOpen, setMenuOpen] = useState(false)
  const [uploadProgress, setUploadProgress] = useState(null) // { name, percent, purpose }
  const [editorOpen, setEditorOpen] = useState(false)
  const bottomRef = useRef(null)
  const fileRef = useRef(null)
  const templateRef = useRef(null)
  const abortRef = useRef(null)
  const busyRef = useRef(false)
  const sessionIdRef = useRef(null)

  useEffect(() => {
    fetch('/api/sessions', { method: 'POST' })
      .then((r) => r.json())
      .then((s) => {
        sessionIdRef.current = s.sessionId
        setSession(s)
      })
      .catch((e) => setError(String(e.message || e)))
  }, [])

  useEffect(() => {
    if (session?.sessionId) sessionIdRef.current = session.sessionId
  }, [session?.sessionId])

  useEffect(() => {
    bottomRef.current?.scrollIntoView({ behavior: 'smooth' })
  }, [session?.messages, streaming, status, uploadProgress])

  async function refresh() {
    const id = sessionIdRef.current
    if (!id) return
    const r = await fetch(`/api/sessions/${id}`)
    if (r.ok) setSession(await r.json())
  }

  async function sendMessage(text, { force = false } = {}) {
    const message = (text ?? input).trim()
    const sessionId = sessionIdRef.current
    if (!sessionId || !message || (busyRef.current && !force)) return
    setInput('')
    busyRef.current = true
    setBusy(true)
    setError('')
    setStreaming('')
    setStatus('正在思考…')
    setSession((prev) => ({
      ...prev,
      messages: [...(prev?.messages || []), { role: 'user', content: message }]
    }))

    try {
      abortRef.current = new AbortController()
      const res = await fetch(`/api/sessions/${sessionId}/chat/stream`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ message }),
        signal: abortRef.current.signal
      })
      if (!res.ok || !res.body) {
        throw new Error(await res.text() || `HTTP ${res.status}`)
      }

      const reader = res.body.getReader()
      const decoder = new TextDecoder()
      let buffer = ''
      let assembled = ''

      while (true) {
        const { value, done } = await reader.read()
        if (done) break
        buffer += decoder.decode(value, { stream: true })
        const parts = buffer.split('\n\n')
        buffer = parts.pop() || ''
        for (const part of parts) {
          const lines = part.split('\n')
          let event = 'message'
          const dataLines = []
          for (const line of lines) {
            if (line.startsWith('event:')) event = line.slice(6).trim()
            if (line.startsWith('data:')) dataLines.push(line.slice(5).trim())
          }
          const raw = dataLines.join('\n')
          if (!raw) continue
          let payload = raw
          try {
            payload = JSON.parse(raw)
          } catch {
            // plain text fallback
          }
          if (event === 'status') {
            const s = typeof payload === 'string' ? payload : (payload.status || '')
            if (s) setStatus(s)
            continue
          }
          if (event === 'delta' || event === 'message') {
            const delta = typeof payload === 'string' ? payload : (payload.delta || '')
            if (!delta) continue
            assembled += delta
            setStreaming(assembled)
            setStatus('')
          }
        }
      }

      if (assembled) {
        setSession((prev) => ({
          ...prev,
          messages: [...(prev.messages || []), { role: 'assistant', content: assembled }]
        }))
      }
      setStreaming('')
      setStatus('')
      await refresh()
    } catch (e) {
      if (e.name !== 'AbortError') setError(e.message || String(e))
      setStreaming('')
      setStatus('')
      await refresh()
    } finally {
      busyRef.current = false
      setBusy(false)
    }
  }

  function uploadWithProgress(file, purpose) {
    const sessionId = sessionIdRef.current
    if (!sessionId || !file) return Promise.reject(new Error('会话未就绪'))
    return new Promise((resolve, reject) => {
      const xhr = new XMLHttpRequest()
      const form = new FormData()
      form.append('file', file)
      xhr.open('POST', `/api/sessions/${sessionId}/upload?purpose=${encodeURIComponent(purpose)}`)
      xhr.upload.onprogress = (e) => {
        if (!e.lengthComputable) return
        const percent = Math.min(99, Math.round((e.loaded / e.total) * 100))
        setUploadProgress({ name: file.name, percent, purpose })
      }
      xhr.onload = () => {
        if (xhr.status >= 200 && xhr.status < 300) {
          setUploadProgress({ name: file.name, percent: 100, purpose })
          try {
            resolve(JSON.parse(xhr.responseText))
          } catch (err) {
            reject(err)
          }
        } else {
          reject(new Error(xhr.responseText || `上传失败 HTTP ${xhr.status}`))
        }
      }
      xhr.onerror = () => reject(new Error('网络错误，上传失败'))
      xhr.send(form)
    })
  }

  async function uploadFile(file, purpose = 'resume') {
    const sessionId = sessionIdRef.current
    if (!sessionId || !file || busyRef.current) return
    busyRef.current = true
    setBusy(true)
    setError('')
    setUploadProgress({ name: file.name, percent: 0, purpose })
    try {
      const next = await uploadWithProgress(file, purpose)
      setSession(next)
      setUploadProgress(null)
      if (purpose === 'template') {
        busyRef.current = false
        setBusy(false)
        return
      }
      // 轻量触发：把控制权交给用户意图，不强行跑完整流水线
      await sendMessage(
        `我刚上传了简历「${file.name}」。请完整解析（事实不要改，可优化表述），然后按我接下来的意图继续；若信息已够也可主动给建议。`,
        { force: true }
      )
    } catch (e) {
      setError(e.message || String(e))
      setUploadProgress(null)
      busyRef.current = false
      setBusy(false)
    }
  }

  async function exportFormat(format, template = 'classic') {
    const sessionId = sessionIdRef.current
    if (!sessionId || busyRef.current) return
    setMenuOpen(false)
    busyRef.current = true
    setBusy(true)
    setError('')
    setStatus('正在生成导出…')
    try {
      const qs = new URLSearchParams({ format, template })
      const gen = await fetch(`/api/sessions/${sessionId}/export?${qs}`, { method: 'POST' })
      if (!gen.ok) throw new Error(await gen.text())
      setSession(await gen.json())
    } catch (e) {
      setError(e.message || String(e))
    } finally {
      setStatus('')
      busyRef.current = false
      setBusy(false)
    }
  }

  function onDrop(e) {
    e.preventDefault()
    setDragOver(false)
    const file = e.dataTransfer.files?.[0]
    if (file) uploadFile(file, 'resume')
  }

  function FileCard({ attachment, align }) {
    if (!attachment) return null
    const kindLabel =
      attachment.kind === 'upload' ? '已上传'
        : attachment.kind === 'template' ? '版式模板'
          : '可下载'
    return (
      <a className={`file-card ${align}`} href={attachment.url} download={attachment.fileName}>
        <div className="file-icon">{(attachment.format || 'file').toUpperCase()}</div>
        <div className="file-meta">
          <div className="file-name">{attachment.fileName}</div>
          <div className="file-sub">{kindLabel} · 点击下载</div>
        </div>
      </a>
    )
  }

  const messages = session?.messages || []
  const defaultPdfTpl = session?.preferOriginalLayout || session?.hasStyleTemplate ? 'original' : 'classic'
  const canEdit = !!(session?.editable || session?.draft || session?.profile?.fullName
    || (session?.profile?.projects && session.profile.projects.length)
    || (session?.profile?.workExperiences && session.profile.workExperiences.length))
  const editorSource = session?.draft || session?.profile

  return (
    <div
      className={`shell ${dragOver ? 'dragover' : ''}`}
      onDragOver={(e) => { e.preventDefault(); setDragOver(true) }}
      onDragLeave={() => setDragOver(false)}
      onDrop={onDrop}
    >
      <header className="topbar">
        <div className="brand">简历 Agent</div>
        <div className="top-actions">
          <button className="ghost" disabled={busy} onClick={() => fileRef.current?.click()}>上传简历</button>
          <button className="ghost" disabled={busy} onClick={() => templateRef.current?.click()}>版式模板</button>
          <button
            className="ghost accent-btn"
            disabled={!canEdit || busy}
            onClick={() => setEditorOpen(true)}
            title={canEdit ? '在线编辑、预览与对照原文' : '请先上传或解析简历'}
          >
            编辑简历
          </button>
          <div className="menu">
            <button className="ghost" disabled={busy} onClick={() => setMenuOpen((v) => !v)}>导出 ▾</button>
            {menuOpen && (
              <div className="menu-panel">
                <div className="menu-label">PDF 模板</div>
                <button onClick={() => exportFormat('pdf', 'original')}>PDF · 原版式/模板</button>
                <button onClick={() => exportFormat('pdf', 'classic')}>PDF · 经典</button>
                <button onClick={() => exportFormat('pdf', 'modern')}>PDF · 现代</button>
                <button onClick={() => exportFormat('pdf', 'compact')}>PDF · 紧凑</button>
                <div className="menu-sep" />
                <button onClick={() => exportFormat('md')}>Markdown</button>
                <button onClick={() => exportFormat('doc')}>Word (.doc)</button>
              </div>
            )}
          </div>
        </div>
      </header>

      <main className="chat">
        {messages.length <= 1 && !streaming && !uploadProgress && (
          <div className="hero">
            <h1>今天想优化哪份简历？</h1>
            <p>拖拽上传简历，或上传一份喜欢的 PDF 版式。可在线编辑、预览，并对照原文 Diff。</p>
          </div>
        )}

        <div className="thread">
          {messages.map((m, i) => (
            <div key={i} className={`row ${m.role}`}>
              <div className="msg">
                {m.attachment && <FileCard attachment={m.attachment} align={m.role} />}
                {m.content ? <div className="bubble">{m.content}</div> : null}
              </div>
            </div>
          ))}
          {uploadProgress && (
            <div className="row user">
              <div className="msg">
                <div className="upload-card">
                  <div className="upload-head">
                    <span className="upload-label">
                      {uploadProgress.purpose === 'template' ? '上传版式模板' : '上传简历'}
                    </span>
                    <span className="upload-pct">{uploadProgress.percent}%</span>
                  </div>
                  <div className="upload-name">{uploadProgress.name}</div>
                  <div className="upload-bar">
                    <div className="upload-bar-fill" style={{ width: `${uploadProgress.percent}%` }} />
                  </div>
                </div>
              </div>
            </div>
          )}
          {streaming && (
            <div className="row assistant">
              <div className="msg">
                <div className="bubble streaming">{streaming}<span className="caret" /></div>
              </div>
            </div>
          )}
          {busy && !streaming && !uploadProgress && (
            <div className="row assistant">
              <div className="msg">
                <div className="bubble thinking">{status || '思考中…'}</div>
              </div>
            </div>
          )}
          <div ref={bottomRef} />
        </div>
      </main>

      {error && <div className="error">{error}</div>}

      <footer className="composer-wrap">
        {(session?.uploadedFileName || session?.templateFileName) && (
          <div className="context-chips">
            {session?.uploadedFileName && <span className="chip">简历 · {session.uploadedFileName}</span>}
            {session?.templateFileName && <span className="chip">模板 · {session.templateFileName}</span>}
            {session?.preferOriginalLayout && <span className="chip subtle">默认原版式导出</span>}
            {session?.userEdited && <span className="chip subtle">已手工编辑</span>}
            {canEdit && (
              <button type="button" className="chip linkish" onClick={() => setEditorOpen(true)}>打开编辑器</button>
            )}
          </div>
        )}
        <div className="composer">
          <div className="composer-tools">
            <button
              type="button"
              className="icon-btn"
              title="上传简历"
              disabled={busy}
              onClick={() => fileRef.current?.click()}
            >
              ＋
            </button>
          </div>
          <textarea
            value={input}
            placeholder="发送消息，或把简历拖到这里…"
            rows={1}
            onChange={(e) => setInput(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === 'Enter' && !e.shiftKey) {
                e.preventDefault()
                sendMessage()
              }
            }}
          />
          <button className="send" disabled={busy || !input.trim()} onClick={() => sendMessage()}>
            发送
          </button>
        </div>
        <div className="hint">
          支持拖拽上传 · 编辑简历边改边预览 · 对照原文 Diff · Enter 发送
        </div>
      </footer>

      <input
        ref={fileRef}
        type="file"
        hidden
        accept=".pdf,.doc,.docx,.txt,.md"
        onChange={(e) => {
          const f = e.target.files?.[0]
          e.target.value = ''
          if (f) uploadFile(f, 'resume')
        }}
      />
      <input
        ref={templateRef}
        type="file"
        hidden
        accept=".pdf,.doc,.docx"
        onChange={(e) => {
          const f = e.target.files?.[0]
          e.target.value = ''
          if (f) uploadFile(f, 'template')
        }}
      />

      <ResumeWorkspace
        open={editorOpen}
        sessionId={session?.sessionId}
        initialProfile={editorSource}
        onClose={() => { setEditorOpen(false); refresh() }}
        onSaved={(s) => setSession(s)}
      />
    </div>
  )
}
