/// <reference types="vite/client" />
import type { CollectionAPI } from '../../shared/types'

declare global {
  interface Window {
    api: CollectionAPI
  }
}
