'use strict'

/**
 * 公众端无障碍工具单测：
 * 锁定 SpeechSynthesis 支持/降级、播报参数、取消策略，以及 aria-live 区域的下一帧写入。
 */
describe('a11y 无障碍工具', () => {
  let a11y
  let speakMock
  let cancelMock
  let getVoicesMock
  let utteranceInstances
  let rafSpy

  beforeEach(() => {
    jest.resetModules()
    document.body.innerHTML = ''
    utteranceInstances = []
    speakMock = jest.fn()
    cancelMock = jest.fn()
    getVoicesMock = jest.fn(() => [
      { lang: 'en-US', name: 'English' },
      { lang: 'zh-CN', name: 'Chinese' }
    ])

    class MockSpeechSynthesisUtterance {
      constructor(text) {
        this.text = text
        utteranceInstances.push(this)
      }
    }

    window.SpeechSynthesisUtterance = MockSpeechSynthesisUtterance
    window.speechSynthesis = {
      cancel: cancelMock,
      getVoices: getVoicesMock,
      speak: speakMock
    }

    rafSpy = jest.spyOn(window, 'requestAnimationFrame').mockImplementation(cb => {
      cb(1)
      return 1
    })

    a11y = require('@/utils/a11y')
  })

  afterEach(() => {
    rafSpy.mockRestore()
    delete window.speechSynthesis
    delete window.SpeechSynthesisUtterance
  })

  test('支持语音合成时按默认中文参数创建朗读并优先选择中文语音', () => {
    expect(a11y.speechSupported).toBe(true)

    const result = a11y.speak('语音验证码 1234')

    expect(result).toBe(true)
    expect(cancelMock).toHaveBeenCalledTimes(1)
    expect(getVoicesMock).toHaveBeenCalledTimes(1)
    expect(speakMock).toHaveBeenCalledTimes(1)
    expect(utteranceInstances).toHaveLength(1)
    expect(utteranceInstances[0]).toMatchObject({
      text: '语音验证码 1234',
      lang: 'zh-CN',
      rate: 0.95,
      pitch: 1,
      voice: { lang: 'zh-CN', name: 'Chinese' }
    })
  })

  test('interrupt=false 时不取消当前朗读，并透传自定义参数', () => {
    a11y.speak('继续朗读', {
      interrupt: false,
      lang: 'yue-CN',
      rate: 1.1,
      pitch: 1.2
    })

    expect(cancelMock).not.toHaveBeenCalled()
    expect(utteranceInstances[0]).toMatchObject({
      lang: 'yue-CN',
      rate: 1.1,
      pitch: 1.2
    })
  })

  test('空文本不触发朗读；底层播报异常时返回 false', () => {
    expect(a11y.speak('')).toBe(false)
    expect(speakMock).not.toHaveBeenCalled()

    speakMock.mockImplementationOnce(() => {
      throw new Error('audio blocked')
    })

    expect(a11y.speak('被浏览器拦截')).toBe(false)
  })

  test('stopSpeak 调用 SpeechSynthesis.cancel', () => {
    a11y.stopSpeak()
    expect(cancelMock).toHaveBeenCalledTimes(1)
  })

  test('浏览器不支持 SpeechSynthesis 时安全降级', () => {
    delete window.speechSynthesis
    jest.resetModules()
    const unsupportedA11y = require('@/utils/a11y')

    expect(unsupportedA11y.speechSupported).toBe(false)
    expect(unsupportedA11y.speak('验证码')).toBe(false)
    expect(() => unsupportedA11y.stopSpeak()).not.toThrow()
  })

  test('announce 向 polite 区域延迟写入并先清空旧文本', () => {
    document.body.innerHTML = `
      <div id="a11y-announcer">
        <div data-role="polite">旧消息</div>
        <div data-role="assertive"></div>
      </div>
    `
    const polite = document.querySelector('[data-role="polite"]')
    rafSpy.mockImplementation(cb => {
      expect(polite.textContent).toBe('')
      cb(1)
      return 1
    })

    a11y.announce('问题已提交')

    expect(rafSpy).toHaveBeenCalledTimes(1)
    expect(polite.textContent).toBe('问题已提交')
  })

  test('assertive 级别只写入紧急播报区域', () => {
    document.body.innerHTML = `
      <div id="a11y-announcer">
        <div data-role="polite">普通旧消息</div>
        <div data-role="assertive"></div>
      </div>
    `

    a11y.announce('提交失败', 'assertive')

    expect(document.querySelector('[data-role="assertive"]').textContent).toBe('提交失败')
    expect(document.querySelector('[data-role="polite"]').textContent).toBe('普通旧消息')
  })

  test('空消息、缺少播报容器或目标区域时安全返回', () => {
    expect(() => a11y.announce('')).not.toThrow()
    expect(rafSpy).not.toHaveBeenCalled()

    expect(() => a11y.announce('无容器')).not.toThrow()

    document.body.innerHTML = '<div id="a11y-announcer"></div>'
    expect(() => a11y.announce('无目标区域')).not.toThrow()
    expect(rafSpy).not.toHaveBeenCalled()
  })
})
