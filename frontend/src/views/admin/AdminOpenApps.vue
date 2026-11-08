<template>
  <div class="open-apps-wrap">
    <el-card>
      <template #header>
        <div class="card-header">
          <span>开放应用</span>
          <el-button type="primary" size="small" @click="openCreate">+ 新建应用</el-button>
        </div>
      </template>

      <el-table :data="apps" v-loading="loading" empty-text="暂无开放应用">
        <el-table-column prop="appName" label="应用名" min-width="120" />
        <el-table-column prop="description" label="描述" min-width="140" show-overflow-tooltip />
        <el-table-column label="上传根路径" min-width="180">
          <template #default="{ row }">
            <code class="root-path">{{ row.rootPathEffective }}</code>
            <el-tag v-if="!row.rootPath" size="small" type="info" class="default-tag">默认</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="默认数据源" width="110">
          <template #default="{ row }">
            <code class="root-path">{{ row.defaultSource || 'oss' }}</code>
            <el-tag v-if="!row.defaultSource" size="small" type="info" class="default-tag">兜底</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="90">
          <template #default="{ row }">
            <el-switch :model-value="row.enabled" @change="v => toggleEnabled(row, v)" />
          </template>
        </el-table-column>
        <el-table-column label="最近使用" width="170">
          <template #default="{ row }">
            <span>{{ formatTime(row.lastUsedAt) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="创建时间" width="170">
          <template #default="{ row }">
            <span>{{ formatTime(row.createdAt) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="230" fixed="right">
          <template #default="{ row }">
            <el-button size="small" @click="openEdit(row)">编辑</el-button>
            <el-button size="small" type="warning" @click="rotate(row)">轮换</el-button>
            <el-button size="small" type="danger" @click="remove(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <!-- 新建应用 -->
    <el-dialog v-model="createVisible" title="新建开放应用" width="520px">
      <el-form :model="createForm" label-width="110px">
        <el-form-item label="应用名">
          <el-input v-model="createForm.appName" placeholder="如 crm（唯一，不含 /）" />
        </el-form-item>
        <el-form-item label="描述">
          <el-input v-model="createForm.description" placeholder="选填" />
        </el-form-item>
        <el-form-item label="上传根路径">
          <el-input v-model="createForm.rootPath" placeholder="选填，如 crm/2026；留空=默认 开放应用/<appName>" />
          <div class="hint">斜杠分隔的虚拟目录；修改已有应用根路径时会同步迁移存量文件</div>
        </el-form-item>
        <el-form-item label="默认数据源">
          <el-select v-model="createForm.defaultSource" placeholder="留空=兜底 oss" clearable style="width:100%">
            <el-option v-for="s in sources" :key="s.id" :value="s.id" :label="`${s.label}（${s.id}）`" />
          </el-select>
          <div class="hint">该应用 SDK 调用未显式传 source 时使用</div>
        </el-form-item>
        <el-form-item label="允许文件类型">
          <!-- 能塞下就全部展示，塞不下才折叠出 +N；悬停用 KPopover 展示完整列表，下拉打开期间收起弹层避免遮挡选项 -->
          <KPopover placement="top" trigger="hover" class="type-select-popover-root">
            <KPopoverTrigger ref="createTriggerRef" class="type-select-trigger">
              <el-select v-model="createForm.allowedContentTypes" multiple collapse-tags :max-collapse-tags="createMaxCollapse" filterable allow-create default-first-option :fit-input-width="true" style="width:100%" placeholder="选择或输入 MIME 类型" @visible-change="v => onTypesDdVisible(v, createTriggerRef)">
                <el-option v-for="t in uploadTypes" :key="t" :value="t" :label="t" :title="t" />
              </el-select>
            </KPopoverTrigger>
            <KPopoverContent v-if="createTypesCollapsed && !typesDdOpen">
              <div class="type-select-pop">
                <code v-for="t in createForm.allowedContentTypes" :key="t">{{ t }}</code>
              </div>
            </KPopoverContent>
          </KPopover>
          <div class="hint">可输入自定义类型，如 application/pdf、text/plain；支持 image/* 这类类型分组，*/* 表示不限类型</div>
        </el-form-item>
        <el-form-item label="大小上限">
          <el-input-number v-model="createForm.maxUploadMb" :min="1" :precision="0" />
          <span class="hint">MiB / 文件</span>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createVisible = false">取消</el-button>
        <el-button type="primary" :loading="creating" @click="submitCreate">创建</el-button>
      </template>
    </el-dialog>

    <!-- 编辑应用（description / rootPath，rootPath 变更触发同步迁移） -->
    <el-dialog v-model="editVisible" title="编辑开放应用" width="520px">
      <el-form :model="editForm" label-width="110px">
        <el-form-item label="应用名">
          <el-input :model-value="editForm.appName" disabled />
        </el-form-item>
        <el-form-item label="描述">
          <el-input v-model="editForm.description" />
        </el-form-item>
        <el-form-item label="上传根路径">
          <el-input v-model="editForm.rootPath" :placeholder="`清空=默认 开放应用/${editForm.appName}`" />
          <div class="hint">
            保存后立即生效：<b>该应用全部已上传文件将同步迁移到新路径</b>，文件较多时耗时较长、请勿关闭页面
          </div>
        </el-form-item>
        <el-form-item label="默认数据源">
          <el-select v-model="editForm.defaultSource" placeholder="清空=兜底 oss" clearable style="width:100%">
            <el-option v-for="s in sources" :key="s.id" :value="s.id" :label="`${s.label}（${s.id}）`" />
          </el-select>
          <div class="hint">该应用 SDK 调用未显式传 source 时使用；只影响后续上传/下载路由，已有文件不受影响</div>
        </el-form-item>
        <el-form-item label="允许文件类型">
          <!-- 能塞下就全部展示，塞不下才折叠出 +N；悬停用 KPopover 展示完整列表，下拉打开期间收起弹层避免遮挡选项 -->
          <KPopover placement="top" trigger="hover" class="type-select-popover-root">
            <KPopoverTrigger ref="editTriggerRef" class="type-select-trigger">
              <el-select v-model="editForm.allowedContentTypes" multiple collapse-tags :max-collapse-tags="editMaxCollapse" filterable allow-create default-first-option :fit-input-width="true" style="width:100%" placeholder="选择或输入 MIME 类型" @visible-change="v => onTypesDdVisible(v, editTriggerRef)">
                <el-option v-for="t in uploadTypes" :key="t" :value="t" :label="t" :title="t" />
              </el-select>
            </KPopoverTrigger>
            <KPopoverContent v-if="editTypesCollapsed && !typesDdOpen">
              <div class="type-select-pop">
                <code v-for="t in editForm.allowedContentTypes" :key="t">{{ t }}</code>
              </div>
            </KPopoverContent>
          </KPopover>
          <div class="hint">可输入自定义类型，如 application/pdf、text/plain；支持 image/* 这类类型分组，*/* 表示不限类型</div>
        </el-form-item>
        <el-form-item label="大小上限">
          <el-input-number v-model="editForm.maxUploadMb" :min="1" :precision="0" />
          <span class="hint">MiB / 文件</span>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="editVisible = false">取消</el-button>
        <el-button type="primary" :loading="editing" @click="submitEdit">
          {{ editing ? '迁移中…' : '保存' }}
        </el-button>
      </template>
    </el-dialog>

    <!-- token 一次性展示（创建 / 轮换共用） -->
    <el-dialog v-model="tokenVisible" title="appToken（仅显示一次）" width="560px" :close-on-click-modal="false">
      <el-alert type="warning" :closable="false" class="token-alert"
                title="请立即复制保存：关闭后无法再次查看，落库仅存哈希。" />
      <div class="token-box">
        <code>{{ tokenShown }}</code>
        <el-button size="small" :type="tokenCopied ? 'success' : 'primary'" @click="copyToken">
          {{ tokenCopied ? '已复制' : '复制' }}
        </el-button>
      </div>
      <div class="hint">接入方以 HTTP 头 <code>Authorization: Bearer {{ tokenShown }}</code> 调用开放 API。</div>
    </el-dialog>
  </div>
</template>

<script setup>
import { nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import api from '../../api'
import { ElMessage, ElMessageBox } from 'element-plus'
import { KPopover, KPopoverTrigger, KPopoverContent } from '@kk-2004/ui-components'
import { copyText } from '../../utils/clipboard'

const apps = ref([])
const loading = ref(false)
const sources = ref([])

// 允许文件类型：下拉打开期间收起 KPopover（避免遮挡选项）
const typesDdOpen = ref(false)
let typesDdTriggerEl = null
const createTriggerRef = ref(null)
const editTriggerRef = ref(null)
const onTypesDdVisible = (visible, triggerRef) => {
  typesDdOpen.value = visible
  if (visible) {
    typesDdTriggerEl = triggerRef?.value?.$el || null
    triggerRef?.value?.$el?.dispatchEvent(new MouseEvent('mouseleave'))
  }
}
// KPopoverContent 只在 isOpen 变化时定位，且模板根节点是 Teleport。内容在 isOpen 仍为 true 期间
// 被卸载又重挂时（下拉开合、measure 引发的 v-if 翻转等多条路径），不会触发定位，弹层停在 top:0/left:0。
// 这里用 MutationObserver 兜底：弹层元素插入 body 或 style 被模板绑定重写时，立即按触发器位置重定位。
const positionTypesPop = () => {
  const pop = document.querySelector('.k-popover:has(> .type-select-pop)')
  if (!pop) return
  const activeRef = createVisible.value ? createTriggerRef : (editVisible.value ? editTriggerRef : null)
  const triggerEl = typesDdTriggerEl || activeRef?.value?.$el || null
  if (!triggerEl || !document.contains(triggerEl)) return
  const r = triggerEl.getBoundingClientRect()
  const top = `${r.top + window.scrollY - pop.offsetHeight}px`
  const left = `${r.left + window.scrollX + r.width / 2 - pop.offsetWidth / 2}px`
  if (pop.style.top !== top) pop.style.top = top
  if (pop.style.left !== left) pop.style.left = left
}
let typesPopObserver = null
onMounted(() => {
  // KPopoverContent 直接 Teleport 到 body，监听 body 即可；自身的回写会再次触发回调，但值相同不再写入，自然收敛
  typesPopObserver = new MutationObserver(positionTypesPop)
  typesPopObserver.observe(document.body, { childList: true, attributes: true, attributeFilter: ['style'] })
})
onBeforeUnmount(() => typesPopObserver?.disconnect())

const formatTime = (v) => {
  if (!v) return '—'
  try {
    const d = new Date(v)
    const pad = n => String(n).padStart(2, '0')
    return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
  } catch { return v }
}

const load = async () => {
  loading.value = true
  try {
    const { data } = await api.adminOpenAppList()
    apps.value = Array.isArray(data) ? data : []
  } catch (e) {
    ElMessage.error(e?.response?.data?.message || '加载失败')
  } finally { loading.value = false }
}
onMounted(async () => {
  load()
  // 默认数据源候选（已启用数据源）
  try {
    const { data } = await api.adminFileSources()
    sources.value = Array.isArray(data) ? data : []
  } catch {}
})

const uploadTypes = [
  '*/*',
  'image/*',
  'audio/*',
  'video/*',
  'text/*',
  'application/pdf',
  'application/zip',
  'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
  'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
  'application/vnd.openxmlformats-officedocument.presentationml.presentation'
]

// ===== 新建 =====
const createVisible = ref(false)
const creating = ref(false)
const createForm = ref({ appName: '', description: '', rootPath: '', defaultSource: '', allowedContentTypes: ['image/*', 'audio/*', 'video/*'], maxUploadMb: 50 })
const openCreate = () => {
  createForm.value = { appName: '', description: '', rootPath: '', defaultSource: '', allowedContentTypes: ['image/*', 'audio/*', 'video/*'], maxUploadMb: 50 }
  createVisible.value = true
}
const submitCreate = async () => {
  const name = (createForm.value.appName || '').trim()
  if (!name) { ElMessage.warning('请输入应用名'); return }
  try {
    creating.value = true
    const { data } = await api.adminOpenAppCreate({
      appName: name,
      description: (createForm.value.description || '').trim(),
      rootPath: (createForm.value.rootPath || '').trim(),
      defaultSource: (createForm.value.defaultSource || '').trim(),
      allowedContentTypes: createForm.value.allowedContentTypes,
      maxUploadBytes: createForm.value.maxUploadMb * 1024 * 1024
    })
    createVisible.value = false
    showToken(data?.token, `应用「${name}」已创建`)
    await load()
  } catch (e) {
    ElMessage.error(e?.response?.data?.message || '创建失败')
  } finally { creating.value = false }
}

// ===== 编辑（rootPath 变更 = 同步迁移） =====
const editVisible = ref(false)
const editing = ref(false)
const editForm = ref({ id: null, appName: '', description: '', rootPath: '', defaultSource: '', allowedContentTypes: ['image/*', 'audio/*', 'video/*'], maxUploadMb: 50 })

// 允许文件类型：按实际宽度折叠。max-collapse-tags 是静态值，这里渲染后测量标签区是否换行，
// 塞得下就逐步放开到全部展示，塞不下才折出 +N（至少保留 1 个标签，过长时自身省略）。
// collapsed 在测量结束后才更新：循环中间态不驱动弹层 v-if，
// 否则删除标签时弹层会随中间态卸载又重挂，KPopover 的 isOpen 未变化导致不重新定位（跑到左上角）。
const setupTypeCollapse = (form, triggerRef) => {
  const maxCollapse = ref(99)
  const collapsed = ref(false)
  const measure = async () => {
    const list = form.value.allowedContentTypes || []
    let m = Math.max(list.length, 1)
    for (;;) {
      maxCollapse.value = m
      await nextTick()
      const selection = triggerRef.value?.$el?.querySelector('.el-select__selection')
      if (!selection) { collapsed.value = false; return }
      // 单行标签高 24px，超过说明已换行（塞不下）
      if (m <= 1 || selection.offsetHeight <= 32) break
      m -= 1
    }
    collapsed.value = maxCollapse.value < list.length
  }
  watch(() => [...(form.value.allowedContentTypes || [])], measure)
  return { maxCollapse, collapsed }
}
const { maxCollapse: createMaxCollapse, collapsed: createTypesCollapsed } = setupTypeCollapse(createForm, createTriggerRef)
const { maxCollapse: editMaxCollapse, collapsed: editTypesCollapsed } = setupTypeCollapse(editForm, editTriggerRef)
const openEdit = (row) => {
  editForm.value = { id: row.id, appName: row.appName, description: row.description || '',
    rootPath: row.rootPath || '', defaultSource: row.defaultSource || '',
    allowedContentTypes: [...row.allowedContentTypes], maxUploadMb: row.maxUploadBytes / 1024 / 1024 }
  editVisible.value = true
}
const submitEdit = async () => {
  const f = editForm.value
  const row = apps.value.find(a => a.id === f.id) || {}
  const newRoot = (f.rootPath || '').trim()
  const rootChanged = newRoot !== (row.rootPath || '')
  const newSource = (f.defaultSource || '').trim()
  const sourceChanged = newSource !== (row.defaultSource || '')
  if (rootChanged) {
    try {
      await ElMessageBox.confirm(
        '修改上传根路径会把该应用全部已上传文件同步迁移到新路径，完成后才返回。确认继续？',
        '根路径迁移', { type: 'warning', confirmButtonText: '开始迁移' }
      )
    } catch { return }
  }
  try {
    editing.value = true
    const payload = { description: (f.description || '').trim(), allowedContentTypes: f.allowedContentTypes, maxUploadBytes: f.maxUploadMb * 1024 * 1024 }
    if (rootChanged) payload.rootPath = newRoot
    if (sourceChanged) payload.defaultSource = newSource
    const { data } = await api.adminOpenAppUpdate(f.id, payload)
    editVisible.value = false
    if (rootChanged && data?.migration) {
      const m = data.migration
      let msg = `已迁移 ${m.moved} 个文件`
      if (m.skipped > 0) msg += `，跳过 ${m.skipped} 个（${(m.skippedFiles || []).join('；')}）`
      ElMessage({ type: m.skipped > 0 ? 'warning' : 'success', message: msg, duration: 6000 })
    } else {
      ElMessage.success('已保存')
    }
    await load()
  } catch (e) {
    ElMessage.error(e?.response?.data?.message || '保存失败')
  } finally { editing.value = false }
}

// ===== 轮换 =====
const rotate = async (row) => {
  try {
    await ElMessageBox.confirm(
      `轮换「${row.appName}」的 appToken？旧 token 立即失效，接入方需更新为新 token。`,
      '轮换确认', { type: 'warning', confirmButtonText: '轮换' }
    )
  } catch { return }
  try {
    const { data } = await api.adminOpenAppRotate(row.id)
    showToken(data?.token, '已轮换，旧 token 立即失效')
  } catch (e) {
    ElMessage.error(e?.response?.data?.message || '轮换失败')
  }
}

// ===== 删除（级联清理文件） =====
const humanSize = (bytes) => {
  if (bytes >= 1024 * 1024 * 1024) return (bytes / 1024 / 1024 / 1024).toFixed(1) + ' GB'
  if (bytes >= 1024 * 1024) return (bytes / 1024 / 1024).toFixed(1) + ' MB'
  if (bytes >= 1024) return (bytes / 1024).toFixed(1) + ' KB'
  return bytes + ' B'
}
const remove = async (row) => {
  let stats = null
  try {
    const { data } = await api.adminOpenAppStats(row.id)
    stats = data
  } catch { /* 统计失败不阻断确认 */ }
  const fileDesc = stats
    ? `该应用名下 <b>${stats.fileCount}</b> 个文件（共 <b>${humanSize(stats.totalBytes)}</b>）将被<b>永久删除且不可恢复</b>，应用记录与 token 一并删除。`
    : '该应用名下全部文件将被<b>永久删除且不可恢复</b>，应用记录与 token 一并删除。'
  try {
    await ElMessageBox.confirm(
      `删除应用「${row.appName}」？${fileDesc}`,
      '删除确认',
      { type: 'error', confirmButtonText: '确认删除', dangerouslyUseHTMLString: true }
    )
  } catch { return }
  try {
    const { data } = await api.adminOpenAppDelete(row.id)
    let msg = `已删除应用及 ${data?.deletedFiles ?? 0} 个文件`
    if (data?.failedObjects > 0) msg += `（${data.failedObjects} 个对象删除失败，可稍后手动清理）`
    ElMessage({ type: data?.failedObjects > 0 ? 'warning' : 'success', message: msg, duration: 6000 })
    await load()
  } catch (e) {
    ElMessage.error(e?.response?.data?.message || '删除失败')
  }
}

// ===== 启停 =====
const toggleEnabled = async (row, enabled) => {
  try {
    await api.adminOpenAppSetEnabled(row.id, enabled)
    row.enabled = enabled
    ElMessage.success(enabled ? '已启用' : '已禁用（token 立即失效）')
  } catch (e) {
    ElMessage.error(e?.response?.data?.message || '操作失败')
  }
}

// ===== token 一次性展示 =====
const tokenVisible = ref(false)
const tokenShown = ref('')
const tokenCopied = ref(false)
const showToken = (token, tip) => {
  tokenShown.value = token || ''
  tokenCopied.value = false
  tokenVisible.value = true
  if (tip) ElMessage.success(tip)
}
const copyToken = async () => {
  try {
    await copyText(tokenShown.value)
    tokenCopied.value = true
    ElMessage.success('已复制')
    setTimeout(() => { tokenCopied.value = false }, 2000)
  } catch {
    ElMessage.error('复制失败')
  }
}
</script>

<style>
/* KPopover 传送到 body 且 z-index 仅 50，会被 el-dialog 遮罩（2000+）盖住；
   KPopoverContent 根节点是 Teleport，class 透传不生效，改用 :has() 从内容侧定位本页的两处弹层 */
.k-popover:has(> .type-select-pop) { z-index: 3000; }
</style>
<style scoped>
.open-apps-wrap { display: flex; flex-direction: column; gap: 20px; }
.card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 15px 20px;
  background-color: var(--kf-header-bg);
  border-bottom: 1px solid var(--kf-border-color);
  border-radius: 8px 8px 0 0;
}
.hint { font-size: 12px; color: var(--kf-muted); margin-left: 10px; line-height: 1.8; }
.intro { margin: 0 0 14px 4px; }
.intro code, .hint code {
  background: var(--kf-hover-bg, rgba(0,0,0,0.05));
  padding: 1px 4px;
  border-radius: 3px;
  font-size: 12px;
}
.root-path {
  background: var(--kf-hover-bg, rgba(0,0,0,0.05));
  padding: 2px 6px;
  border-radius: 4px;
  font-size: 12px;
}
.default-tag { margin-left: 6px; }
.token-alert { margin-bottom: 12px; }
.token-box {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 14px;
  border: 1px dashed var(--kf-border);
  border-radius: 8px;
  background: var(--kf-hover-bg, rgba(0,0,0,0.03));
  margin-bottom: 8px;
}
.token-box code {
  flex: 1;
  word-break: break-all;
  font-size: 13px;
}

/* 允许文件类型选择器：KPopover 撑满表单项宽度；单个标签放不下时显示省略号 */
.type-select-popover-root { display: block; width: 100%; }
.type-select-trigger {
  display: block;
  width: 100%;
  min-width: 0;
  max-width: 100%;
}
.type-select-trigger :deep(.el-select__selection .el-tag) { max-width: 100%; }
.type-select-trigger :deep(.el-select__selection .el-tag__content) {
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  vertical-align: bottom;
}
.type-select-pop {
  display: flex;
  flex-direction: column;
  gap: 4px;
  max-width: 320px;
  line-height: 1.5;
}
.type-select-pop code {
  font-size: 12px;
  overflow-wrap: anywhere;
}
</style>
