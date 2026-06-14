<template>
  <router-view v-slot="{ Component }">
    <Transition name="page" mode="out-in">
      <component :is="Component" />
    </Transition>
  </router-view>
</template>

<script setup>
import { onMounted } from 'vue'
import request from './utils/request'

onMounted(async () => {
  try { await request.get('/csrf/') } catch {}
})
</script>

<style>
.page-enter-active {
  transition: opacity 0.22s ease, transform 0.22s ease;
}
.page-leave-active {
  transition: opacity 0.15s ease;
}
.page-enter-from {
  opacity: 0;
  transform: translateY(12px);
}
.page-leave-to {
  opacity: 0;
}
</style>
