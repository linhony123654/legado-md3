import axios from 'axios'

const SECOND = 1000

const ajax = axios.create({
  baseURL:
    import.meta.env.MODE === 'standalone' ? '/api/v1/' :
    import.meta.env.DEV && import.meta.env.VITE_API ? new URL('/__device__/', location.origin).href :
    /\/vue\/(?:index\.html)?$/.test(location.pathname) ? new URL('../', location.href).href :
    location.origin,
  timeout: 120 * SECOND,
})

export default ajax
