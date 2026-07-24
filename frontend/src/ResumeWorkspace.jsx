import { useEffect, useMemo, useState } from 'react'

function emptyProfile() {
  return {
    fullName: '',
    phone: '',
    email: '',
    city: '',
    currentTitle: '',
    targetTitle: '',
    yearsOfExperience: null,
    summary: '',
    skills: [],
    certificates: [],
    education: [],
    workExperiences: [],
    projects: []
  }
}

function cloneProfile(src) {
  return JSON.parse(JSON.stringify(src || emptyProfile()))
}

export function ResumeEditor({ value, onChange }) {
  const profile = value || emptyProfile()

  function patch(partial) {
    onChange({ ...profile, ...partial })
  }

  function updateWork(i, partial) {
    const list = [...(profile.workExperiences || [])]
    list[i] = { ...list[i], ...partial }
    patch({ workExperiences: list })
  }

  function updateProject(i, partial) {
    const list = [...(profile.projects || [])]
    list[i] = { ...list[i], ...partial }
    patch({ projects: list })
  }

  function updateEdu(i, partial) {
    const list = [...(profile.education || [])]
    list[i] = { ...list[i], ...partial }
    patch({ education: list })
  }

  return (
    <div className="editor-form">
      <section className="ed-section">
        <h3>基本信息</h3>
        <div className="ed-grid">
          <label>姓名<input value={profile.fullName || ''} onChange={(e) => patch({ fullName: e.target.value })} /></label>
          <label>电话<input value={profile.phone || ''} onChange={(e) => patch({ phone: e.target.value })} /></label>
          <label>邮箱<input value={profile.email || ''} onChange={(e) => patch({ email: e.target.value })} /></label>
          <label>城市<input value={profile.city || ''} onChange={(e) => patch({ city: e.target.value })} /></label>
          <label>当前职位<input value={profile.currentTitle || ''} onChange={(e) => patch({ currentTitle: e.target.value })} /></label>
          <label>求职意向<input value={profile.targetTitle || ''} onChange={(e) => patch({ targetTitle: e.target.value })} /></label>
          <label>工作年限<input type="number" min="0" value={profile.yearsOfExperience ?? ''} onChange={(e) => patch({ yearsOfExperience: e.target.value === '' ? null : Number(e.target.value) })} /></label>
        </div>
      </section>

      <section className="ed-section">
        <h3>个人优势</h3>
        <textarea
          className="ed-textarea"
          rows={5}
          value={profile.summary || ''}
          onChange={(e) => patch({ summary: e.target.value })}
        />
      </section>

      <section className="ed-section">
        <h3>专业技能</h3>
        <textarea
          className="ed-textarea"
          rows={3}
          placeholder="用顿号或逗号分隔"
          value={(profile.skills || []).join(' · ')}
          onChange={(e) => patch({
            skills: e.target.value.split(/[·,，、;/|]+/).map((s) => s.trim()).filter(Boolean)
          })}
        />
      </section>

      <section className="ed-section">
        <div className="ed-section-head">
          <h3>工作经历</h3>
          <button type="button" className="ed-mini" onClick={() => patch({
            workExperiences: [...(profile.workExperiences || []), { company: '', title: '', startDate: '', endDate: '', highlights: [''] }]
          })}>+ 添加</button>
        </div>
        {(profile.workExperiences || []).map((w, i) => (
          <div className="ed-card" key={i}>
            <div className="ed-card-head">
              <strong>工作 {i + 1}</strong>
              <button type="button" className="ed-mini danger" onClick={() => {
                const list = [...profile.workExperiences]
                list.splice(i, 1)
                patch({ workExperiences: list })
              }}>删除</button>
            </div>
            <div className="ed-grid">
              <label>公司<input value={w.company || ''} onChange={(e) => updateWork(i, { company: e.target.value })} /></label>
              <label>职位<input value={w.title || ''} onChange={(e) => updateWork(i, { title: e.target.value })} /></label>
              <label>开始<input value={w.startDate || ''} onChange={(e) => updateWork(i, { startDate: e.target.value })} /></label>
              <label>结束<input value={w.endDate || ''} onChange={(e) => updateWork(i, { endDate: e.target.value })} /></label>
            </div>
            <label className="ed-block">亮点（每行一条）
              <textarea
                className="ed-textarea"
                rows={4}
                value={(w.highlights || []).join('\n')}
                onChange={(e) => updateWork(i, { highlights: e.target.value.split('\n') })}
              />
            </label>
          </div>
        ))}
      </section>

      <section className="ed-section">
        <div className="ed-section-head">
          <h3>项目经历</h3>
          <button type="button" className="ed-mini" onClick={() => patch({
            projects: [...(profile.projects || []), { name: '', role: '', period: '', description: '', achievements: [''], techStack: [] }]
          })}>+ 添加</button>
        </div>
        {(profile.projects || []).map((p, i) => (
          <div className="ed-card" key={i}>
            <div className="ed-card-head">
              <strong>项目 {i + 1}</strong>
              <button type="button" className="ed-mini danger" onClick={() => {
                const list = [...profile.projects]
                list.splice(i, 1)
                patch({ projects: list })
              }}>删除</button>
            </div>
            <div className="ed-grid">
              <label>项目名<input value={p.name || ''} onChange={(e) => updateProject(i, { name: e.target.value })} /></label>
              <label>角色<input value={p.role || ''} onChange={(e) => updateProject(i, { role: e.target.value })} /></label>
              <label>周期<input value={p.period || ''} onChange={(e) => updateProject(i, { period: e.target.value })} /></label>
              <label>技术栈<input value={(p.techStack || []).join(', ')} onChange={(e) => updateProject(i, {
                techStack: e.target.value.split(/[,，、;/|]+/).map((s) => s.trim()).filter(Boolean)
              })} /></label>
            </div>
            <label className="ed-block">描述
              <textarea className="ed-textarea" rows={3} value={p.description || ''} onChange={(e) => updateProject(i, { description: e.target.value })} />
            </label>
            <label className="ed-block">成果（每行一条）
              <textarea
                className="ed-textarea"
                rows={4}
                value={(p.achievements || []).join('\n')}
                onChange={(e) => updateProject(i, { achievements: e.target.value.split('\n') })}
              />
            </label>
          </div>
        ))}
      </section>

      <section className="ed-section">
        <div className="ed-section-head">
          <h3>教育经历</h3>
          <button type="button" className="ed-mini" onClick={() => patch({
            education: [...(profile.education || []), { school: '', degree: '', major: '', startDate: '', endDate: '' }]
          })}>+ 添加</button>
        </div>
        {(profile.education || []).map((e, i) => (
          <div className="ed-card" key={i}>
            <div className="ed-grid">
              <label>学校<input value={e.school || ''} onChange={(ev) => updateEdu(i, { school: ev.target.value })} /></label>
              <label>学历<input value={e.degree || ''} onChange={(ev) => updateEdu(i, { degree: ev.target.value })} /></label>
              <label>专业<input value={e.major || ''} onChange={(ev) => updateEdu(i, { major: ev.target.value })} /></label>
              <label>开始<input value={e.startDate || ''} onChange={(ev) => updateEdu(i, { startDate: ev.target.value })} /></label>
              <label>结束<input value={e.endDate || ''} onChange={(ev) => updateEdu(i, { endDate: ev.target.value })} /></label>
            </div>
          </div>
        ))}
      </section>
    </div>
  )
}

export function ResumePreview({ html, loading }) {
  return (
    <div className="preview-pane">
      {loading && <div className="preview-loading">预览更新中…</div>}
      <iframe title="resume-preview" className="preview-frame" srcDoc={html || '<p style="padding:24px;color:#888">暂无预览</p>'} />
    </div>
  )
}

export function ResumeDiff({ diff, loading }) {
  if (loading) return <div className="diff-pane"><div className="preview-loading">对照生成中…</div></div>
  if (!diff) return <div className="diff-pane"><div className="preview-loading">暂无对照数据</div></div>

  const changes = (diff.changes || []).filter((c) => c.status !== 'unchanged')
  return (
    <div className="diff-pane">
      <div className="diff-summary">
        <span>共 {diff.changedCount ?? changes.length} 处变更</span>
        {(diff.warnings || []).map((w, i) => (
          <div className="diff-warn" key={i}>{w}</div>
        ))}
      </div>
      {changes.length > 0 && (
        <div className="diff-changes">
          {changes.map((c, i) => (
            <div className={`diff-change ${c.status}`} key={i}>
              <div className="diff-path">{c.path} · {statusLabel(c.status)}</div>
              {c.before != null && <pre className="diff-before">{c.before}</pre>}
              {c.after != null && <pre className="diff-after">{c.after}</pre>}
            </div>
          ))}
        </div>
      )}
      <div className="diff-lines">
        {(diff.lineDiff || []).map((line, i) => (
          <div className={`diff-line ${line.type}`} key={i}>
            <div className="diff-col left">{line.left ?? ''}</div>
            <div className="diff-col right">{line.right ?? ''}</div>
          </div>
        ))}
      </div>
    </div>
  )
}

function statusLabel(s) {
  return ({ added: '新增', removed: '删除', changed: '修改' })[s] || s
}

export default function ResumeWorkspace({
  sessionId,
  initialProfile,
  open,
  onClose,
  onSaved
}) {
  const [tab, setTab] = useState('edit') // edit | diff
  const [profile, setProfile] = useState(() => cloneProfile(initialProfile))
  const [saveState, setSaveState] = useState('idle') // idle | dirty | saving | saved | error
  const [previewHtml, setPreviewHtml] = useState('')
  const [previewLoading, setPreviewLoading] = useState(false)
  const [diff, setDiff] = useState(null)
  const [diffLoading, setDiffLoading] = useState(false)
  const [error, setError] = useState('')

  useEffect(() => {
    if (!open) return
    setProfile(cloneProfile(initialProfile))
    setSaveState('idle')
    setTab('edit')
    setError('')
    // 仅在打开时灌入，避免 onSaved 回写 session 导致循环重置
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open])

  // debounce preview + autosave
  useEffect(() => {
    if (!open || !sessionId) return
    setSaveState((s) => (s === 'idle' ? 'dirty' : 'dirty'))
    const t = setTimeout(async () => {
      setPreviewLoading(true)
      setSaveState('saving')
      try {
        const [prevRes, saveRes] = await Promise.all([
          fetch(`/api/sessions/${sessionId}/preview`, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(profile)
          }),
          fetch(`/api/sessions/${sessionId}/draft`, {
            method: 'PUT',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(profile)
          })
        ])
        if (!prevRes.ok) throw new Error(await prevRes.text())
        if (!saveRes.ok) throw new Error(await saveRes.text())
        const prev = await prevRes.json()
        setPreviewHtml(prev.html || '')
        const saved = await saveRes.json()
        setSaveState('saved')
        onSaved?.(saved)
      } catch (e) {
        setError(e.message || String(e))
        setSaveState('error')
      } finally {
        setPreviewLoading(false)
      }
    }, 450)
    return () => clearTimeout(t)
  }, [profile, open, sessionId])

  useEffect(() => {
    if (!open || tab !== 'diff' || !sessionId) return
    let cancelled = false
    ;(async () => {
      setDiffLoading(true)
      try {
        // ensure latest draft saved first
        await fetch(`/api/sessions/${sessionId}/draft`, {
          method: 'PUT',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify(profile)
        })
        const r = await fetch(`/api/sessions/${sessionId}/diff`)
        if (!r.ok) throw new Error(await r.text())
        const data = await r.json()
        if (!cancelled) setDiff(data)
      } catch (e) {
        if (!cancelled) setError(e.message || String(e))
      } finally {
        if (!cancelled) setDiffLoading(false)
      }
    })()
    return () => { cancelled = true }
  }, [tab, open, sessionId, profile])

  const saveLabel = useMemo(() => {
    if (saveState === 'saving') return '保存中…'
    if (saveState === 'saved') return '已自动保存'
    if (saveState === 'dirty') return '有未保存更改'
    if (saveState === 'error') return '保存失败'
    return '就绪'
  }, [saveState])

  if (!open) return null

  return (
    <div className="workspace-overlay">
      <div className="workspace">
        <header className="workspace-bar">
          <div className="workspace-tabs">
            <button type="button" className={tab === 'edit' ? 'active' : ''} onClick={() => setTab('edit')}>编辑预览</button>
            <button type="button" className={tab === 'diff' ? 'active' : ''} onClick={() => setTab('diff')}>对照原文</button>
          </div>
          <div className="workspace-meta">
            <span className={`save-pill ${saveState}`}>{saveLabel}</span>
            <button type="button" className="ghost" onClick={onClose}>关闭</button>
          </div>
        </header>
        {error && <div className="error workspace-error">{error}</div>}
        {tab === 'edit' ? (
          <div className="workspace-split">
            <div className="workspace-left">
              <ResumeEditor value={profile} onChange={setProfile} />
            </div>
            <div className="workspace-right">
              <ResumePreview html={previewHtml} loading={previewLoading} />
            </div>
          </div>
        ) : (
          <ResumeDiff diff={diff} loading={diffLoading} />
        )}
      </div>
    </div>
  )
}
