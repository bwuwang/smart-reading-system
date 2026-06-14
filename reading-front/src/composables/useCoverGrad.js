// 书封面渐变配色 — 在 Bookshelf 和 ReadBook 中共享
const catGrads = {
  '文学': 'linear-gradient(135deg,#667eea,#764ba2)',
  '历史': 'linear-gradient(135deg,#d4943a,#a9521a)',
  '科技': 'linear-gradient(135deg,#4facfe,#00c6ff)',
  '经济': 'linear-gradient(135deg,#43e97b,#38f9d7)',
  '哲学': 'linear-gradient(135deg,#30cfd0,#5a7df6)',
  '其他': 'linear-gradient(135deg,#a18cd1,#fbc2eb)',
}
const fallback = [
  'linear-gradient(135deg,#667eea,#764ba2)',
  'linear-gradient(135deg,#f093fb,#f5576c)',
  'linear-gradient(135deg,#4facfe,#00c6ff)',
  'linear-gradient(135deg,#43e97b,#38f9d7)',
  'linear-gradient(135deg,#fa709a,#fee140)',
  'linear-gradient(135deg,#30cfd0,#5a7df6)',
]

export function useCoverGrad() {
  function getCoverGrad(name, category) {
    if (category && catGrads[category]) return catGrads[category]
    return fallback[(( name || '').charCodeAt(0) || 0) % fallback.length]
  }
  return { getCoverGrad }
}
