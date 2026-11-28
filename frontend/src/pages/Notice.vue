<script setup lang="ts">
defineProps<{title:string;text:string}>()
</script>
<template><div class="container page notice-page"><div class="eyebrow muted">PULSEPASS</div><h1 class="page-title">{{ title }}</h1><p>{{ text }}</p><RouterLink to="/" class="button dark">返回活动列表 ↗</RouterLink></div></template>
