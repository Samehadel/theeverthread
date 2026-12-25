<#macro content>
  <#if (pageId!'') == 'login'>
    <aside class="everthread-story" aria-labelledby="everthread-story-title">
      <div class="story-content">
        <p class="everthread-eyebrow">${msg("everthreadStoryEyebrow")}</p>
        <h2 id="everthread-story-title">${msg("everthreadStoryTitle")}
          <span>${msg("everthreadStoryHighlight")}</span>
        </h2>
        <p class="story-intro">${msg("everthreadStoryIntro")}</p>
        <div class="memory-illustration" aria-hidden="true">
          <div class="memory-orbit"></div>
          <div class="memory-orbit orbit-two"></div>
          <div class="memory-spark spark-one">✦</div>
          <div class="memory-spark spark-two">✦</div>
          <div class="memory-note note-back">
            <span class="note-symbol">◇</span>
            <span>${msg("everthreadNoteContext")}</span>
            <div class="note-line"></div>
            <div class="note-line short"></div>
          </div>
          <div class="memory-note note-front">
            <div class="note-top">
              <span class="note-symbol">↗</span><span class="note-dots">•••</span>
            </div>
            <span class="note-label">${msg("everthreadNoteLabel")}</span>
            <strong>${msg("everthreadNoteText")}</strong>
            <div class="note-line"></div>
            <div class="note-line short"></div>
            <div class="note-footer">
              <span class="note-check">✓</span>${msg("everthreadNoteFooter")}
            </div>
          </div>
          <span class="memory-caption">${msg("everthreadNoteCaption")}</span>
        </div>
        <p class="story-outro">${msg("everthreadStoryOutro")}</p>
      </div>
    </aside>
    <p class="everthread-eyebrow everthread-form-eyebrow">${msg("everthreadFormEyebrow")}</p>
    <p class="everthread-form-intro">${msg("everthreadFormIntro")}</p>
  </#if>
</#macro>
