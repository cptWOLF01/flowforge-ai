import {defineConfig} from '@playwright/test'
export default defineConfig({testDir:'./e2e',timeout:60000,use:{baseURL:'http://127.0.0.1:8098',viewport:{width:1450,height:900},screenshot:'only-on-failure'}})
