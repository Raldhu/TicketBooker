import { Component, type ReactNode } from 'react'

/** Shows [fallback] when something inside can't be drawn, e.g. 3D in a browser without WebGL. */
export class ErrorBoundary extends Component<{ fallback: ReactNode; children: ReactNode }, { failed: boolean }> {
  override state = { failed: false }

  static getDerivedStateFromError() {
    return { failed: true }
  }

  override render() {
    return this.state.failed ? this.props.fallback : this.props.children
  }
}
