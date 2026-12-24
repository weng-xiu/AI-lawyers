'use strict'

/**
 * 公众端适老关怀模式单测：
 * 锁定三档字号、高对比根节点映射、本地持久化/恢复、语言归一与登录后同步。
 */
jest.mock('@/store', () => ({
  getters: { token: null }
}))

jest.mock('@/utils/http', () => jest.fn(() => Promise.resolve({ code: 200 })))

import store from '@/store'
import http from '@/utils/http'
import careMode, {
  FONT_SCALES,
  state,
  applyCareMode,
  setFontScale,
  setHighContrast,
  setLanguage,
  initCareMode
} from '@/utils/careMode'

const STORAGE_KEY = 'ai-lawyers-care-mode'
const LANG_KEY = 'ai-lawyers-language'

function resetState() {
  state.fontScale = 'normal'
  state.highContrast = false
  state.languagePreference = 'zh-CN'
  state.ready = false
  document.documentElement.removeAttribute('data-font-scale')
  document.documentElement.removeAttribute('data-high-contrast')
  document.documentElement.classList.remove('care-large', 'care-xlarge', 'care-high-contrast')
  localStorage.clear()
  store.getters.token = null
  http.mockClear()
}

describe('公众端关怀模式', () => {
  beforeEach(resetState)

  test('提供三档字号配置', () => {
    expect(FONT_SCALES.map(item => item.value)).toEqual(['normal', 'large', 'xlarge'])
    expect(FONT_SCALES.map(item => item.size)).toEqual(['14px', '18px', '22px'])
  })

  test('切换字号与高对比时更新根节点、本地存储和服务端偏好', () => {
    store.getters.token = 'token-1'

    setFontScale('xlarge')

    expect(state.fontScale).toBe('xlarge')
    expect(document.documentElement.classList).toContain('care-xlarge')
    expect(document.documentElement.getAttribute('data-font-scale')).toBe('xlarge')
    expect(JSON.parse(localStorage.getItem(STORAGE_KEY))).toEqual({
      fontScale: 'xlarge',
      highContrast: false
    })
    expect(localStorage.getItem(LANG_KEY)).toBe('zh-CN')
    expect(http).toHaveBeenCalledWith(expect.objectContaining({
      url: '/lawyers/portal/preference',
      method: 'post',
      data: { languagePreference: 'zh-CN', careMode: 1 }
    }))

    setHighContrast(true)

    expect(document.documentElement.classList).toContain('care-high-contrast')
    expect(document.documentElement.getAttribute('data-high-contrast')).toBe('true')
    expect(JSON.parse(localStorage.getItem(STORAGE_KEY))).toEqual({
      fontScale: 'xlarge',
      highContrast: true
    })
    expect(http).toHaveBeenLastCalledWith(expect.objectContaining({
      data: { languagePreference: 'zh-CN', careMode: 1 }
    }))
  })

  test('非法字号与未登录状态不写服务端，但本地有效设置仍生效', () => {
    setFontScale('huge')

    expect(state.fontScale).toBe('normal')
    expect(localStorage.getItem(STORAGE_KEY)).toBeNull()
    expect(http).not.toHaveBeenCalled()

    setHighContrast(false)
    expect(localStorage.getItem(STORAGE_KEY)).toBe(JSON.stringify({
      fontScale: 'normal',
      highContrast: false
    }))
    expect(http).not.toHaveBeenCalled()
  })

  test('语言只保留粤语值，其余归一为简体中文并同步', () => {
    store.getters.token = 'token-1'

    setLanguage('yue-CN')
    expect(state.languagePreference).toBe('yue-CN')
    expect(localStorage.getItem(LANG_KEY)).toBe('yue-CN')
    expect(http).toHaveBeenLastCalledWith(expect.objectContaining({
      data: { languagePreference: 'yue-CN', careMode: 0 }
    }))

    setLanguage('en-US')
    expect(state.languagePreference).toBe('zh-CN')
    expect(localStorage.getItem(LANG_KEY)).toBe('zh-CN')
  })

  test('初始化恢复合法关怀模式配置并应用到根节点', () => {
    localStorage.setItem(STORAGE_KEY, JSON.stringify({
      fontScale: 'large',
      highContrast: true
    }))

    initCareMode()

    expect(state).toMatchObject({
      fontScale: 'large',
      highContrast: true,
      ready: true
    })
    expect(Array.from(document.documentElement.classList)).toEqual(expect.arrayContaining([
      'care-large',
      'care-high-contrast'
    ]))
    expect(document.documentElement.getAttribute('data-font-scale')).toBe('large')
    expect(document.documentElement.getAttribute('data-high-contrast')).toBe('true')
  })

  test('损坏 JSON 与非法字号枚举安全回落默认状态', () => {
    localStorage.setItem(STORAGE_KEY, '{broken-json')
    initCareMode()

    expect(state).toMatchObject({ fontScale: 'normal', highContrast: false, ready: true })
    expect(document.documentElement.getAttribute('data-font-scale')).toBe('normal')

    state.ready = false
    localStorage.setItem(STORAGE_KEY, JSON.stringify({ fontScale: 'huge', highContrast: 'yes' }))
    initCareMode()

    expect(state.fontScale).toBe('normal')
    expect(state.highContrast).toBe(true)
  })

  test('初始化只读取一次，后续本地变更不会覆盖运行时状态', () => {
    initCareMode()
    expect(state.ready).toBe(true)

    localStorage.setItem(STORAGE_KEY, JSON.stringify({ fontScale: 'xlarge' }))
    initCareMode()

    expect(state.fontScale).toBe('normal')
    expect(document.documentElement.classList).not.toContain('care-xlarge')
  })

  test('applyCareMode 清理旧档位后只保留当前状态对应的类名', () => {
    document.documentElement.classList.add('care-large', 'care-high-contrast')
    state.fontScale = 'normal'
    state.highContrast = false

    applyCareMode()

    expect(document.documentElement.classList).not.toContain('care-large')
    expect(document.documentElement.classList).not.toContain('care-xlarge')
    expect(document.documentElement.classList).not.toContain('care-high-contrast')
    expect(document.documentElement.getAttribute('data-font-scale')).toBe('normal')
    expect(document.documentElement.getAttribute('data-high-contrast')).toBe('false')
  })

  test('Vue 插件安装时注入 $care 并初始化', () => {
    localStorage.setItem(STORAGE_KEY, JSON.stringify({ fontScale: 'large' }))

    function FakeVue() {}
    careMode.install(FakeVue)

    expect(FakeVue.prototype.$care).toEqual(expect.objectContaining({
      state,
      fontScales: FONT_SCALES,
      setFontScale,
      setHighContrast,
      setLanguage
    }))
    expect(state.fontScale).toBe('large')
    expect(state.ready).toBe(true)
  })
})
