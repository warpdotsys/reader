import { defineComponent, getCurrentInstance, nextTick, onBeforeUnmount, onMounted, onUpdated, reactive, ref, shallowRef, watch } from "vue";

// 虚拟滚动列表
//
// 只渲染可视区 + buffer 内的项，支撑长列表（书籍列表、章节目录）。
// 通过 ResizeObserver 观测每项实际高度，支持不定高列表。
//
// 被 Index.vue（书架）与 PopCatalog.vue（目录）共用，由 splitChunks 拆成
// index~reader 共享分块，两个路由不重复下载。

const VirtList = defineComponent({
  name: "VirtList",
  props: {
    list: { type: Array, default: () => [] },
    itemKey: { type: [String, Number], required: true },
    minSize: { type: Number, default: 20 },
    itemGap: { type: Number, default: 0 },
    renderControl: { type: Function, default: undefined },
    fixed: { type: Boolean, default: false },
    buffer: { type: Number, default: 0 },
    bufferTop: { type: Number, default: 0 },
    bufferBottom: { type: Number, default: 0 },
    scrollDistance: { type: Number, default: 0 },
    horizontal: { type: Boolean, default: false },
    start: { type: Number, default: 0 },
    offset: { type: Number, default: 0 },
    listStyle: { type: [String, Array, Object], default: "" },
    listClass: { type: [String, Array, Object], default: "" },
    itemStyle: { type: [String, Array, Object, Function], default: "" },
    itemClass: { type: [String, Array, Object, Function], default: "" }
  },
  emits: ["scroll", "toTop", "toBottom", "itemResize", "rangeUpdate"],
  setup(props, { emit }) {
    const clientRefEl = ref(null);
    const listRefEl = ref(null);
    // Vue 2 不支持 Map/Set 的响应式（控制台会持续 warn
    // "Vue 2 does not support reactive collection types such as Map or Set"）。
    // 这里只用作「itemKey → 高度」的查找表，用普通对象即可，
    // 改动后外部无引用受影响（已 grep 确认）。
    const sizesMap = reactive({});
    const reactiveData = reactive({
      scrollTop: 0,
      viewportSize: 0,
      clientSize: 0,
      renderBegin: 0,
      renderEnd: 0,
      virtualSize: 0,
      inViewBegin: 0,
      inViewEnd: 0,
      bufferTop: props.bufferTop || props.buffer,
      bufferBottom: props.bufferBottom || props.buffer
    });
    const renderList = shallowRef([]);
    let resizeObserver = null;

    const getItemSize = item => {
      if (!item) {
        return props.minSize;
      }
      return sizesMap[item[props.itemKey]] || props.minSize;
    };
    /*
     * getOffset / listTotalSize 原来是每次调用都线性扫一遍。
     *
     * 目录有 3099 章：listTotalSize() 在 render 函数里被调用，也就是**每一帧**
     * 都遍历 3099 项；getOffset() 又被 updateRange / scrollToIndex 反复调用。
     * 实测打开目录有一个约 900ms 的长任务，主要就是这里。
     *
     * 改成前缀和：offsets[i] 是第 i 项的起始位置，offsets[n] 是总高度。
     * 只在「列表长度变了」或「某项量到了新尺寸」时重建。
     */
    let offsets = null;
    let offsetsVersion = -1;
    let sizesVersion = 0;

    const ensureOffsets = () => {
      if (offsets && offsetsVersion === sizesVersion && offsets.length === props.list.length + 1) {
        return offsets;
      }
      const n = props.list.length;
      const arr = new Array(n + 1);
      let top = 0;
      for (let i = 0; i < n; i++) {
        arr[i] = top;
        top += getItemSize(props.list[i]) + props.itemGap;
      }
      arr[n] = top;
      offsets = arr;
      offsetsVersion = sizesVersion;
      return arr;
    };

    const getOffset = index => {
      const arr = ensureOffsets();
      const i = index < 0 ? 0 : index > props.list.length ? props.list.length : index;
      return arr[i] || 0;
    };
    const listTotalSize = () => {
      const arr = ensureOffsets();
      return arr[props.list.length] || 0;
    };
    const updateRange = () => {
      const client = clientRefEl.value;
      if (!client) {
        return;
      }
      const scrollTop = client.scrollTop;
      const height = client.clientHeight || 0;
      reactiveData.scrollTop = scrollTop;
      reactiveData.viewportSize = height;
      reactiveData.clientSize = height;
      if (!props.list.length) {
        reactiveData.renderBegin = 0;
        reactiveData.renderEnd = -1;
        reactiveData.virtualSize = 0;
        renderList.value = [];
        return;
      }
      let begin = 0;
      let acc = 0;
      for (let i = 0; i < props.list.length; i++) {
        const size = getItemSize(props.list[i]) + props.itemGap;
        if (acc + size > scrollTop - props.minSize) {
          begin = i;
          break;
        }
        acc += size;
      }
      let end = begin;
      let acc2 = 0;
      for (let i = begin; i < props.list.length; i++) {
        acc2 += getItemSize(props.list[i]) + props.itemGap;
        end = i;
        if (acc2 > height + props.minSize * 2) {
          break;
        }
      }
      const inViewBegin = Math.max(0, begin - reactiveData.bufferTop);
      const inViewEnd = Math.min(
        props.list.length - 1,
        end + 2 + reactiveData.bufferBottom
      );
      reactiveData.inViewBegin = inViewBegin;
      reactiveData.inViewEnd = inViewEnd;
      if (props.renderControl) {
        const ctrl = props.renderControl(inViewBegin, inViewEnd);
        reactiveData.renderBegin = Math.max(0, ctrl.begin);
        reactiveData.renderEnd = Math.min(props.list.length - 1, ctrl.end);
      } else {
        reactiveData.renderBegin = inViewBegin;
        reactiveData.renderEnd = inViewEnd;
      }
      reactiveData.virtualSize = getOffset(reactiveData.renderBegin);
      renderList.value = props.list.slice(
        reactiveData.renderBegin,
        reactiveData.renderEnd + 1
      );
      emit("rangeUpdate", reactiveData.renderBegin, reactiveData.renderEnd);
    };
    const manualRender = (begin, end) => {
      const b = Math.max(0, begin);
      const e = Math.min(props.list.length - 1, end);
      reactiveData.renderBegin = b;
      reactiveData.renderEnd = e;
      reactiveData.virtualSize = getOffset(b);
      renderList.value = props.list.slice(b, e + 1);
    };
    const forceUpdate = () => {
      updateRange();
    };
    const reset = () => {
      reactiveData.renderBegin = 0;
      reactiveData.renderEnd = -1;
      reactiveData.virtualSize = 0;
      reactiveData.inViewBegin = 0;
      reactiveData.inViewEnd = 0;
      renderList.value = [];
    };
    const scrollToIndex = index => {
      const client = clientRefEl.value;
      if (!client || !props.list.length) {
        return;
      }
      const idx = Math.max(0, Math.min(index, props.list.length - 1));
      client.scrollTop = getOffset(idx);
      updateRange();
    };
    const scrollToTop = () => {
      scrollToIndex(0);
      emit("toTop", 0);
    };
    const scrollToBottom = () => {
      scrollToIndex(props.list.length - 1);
      emit("toBottom", props.list.length - 1);
    };
    const scrollToOffset = offset => {
      const client = clientRefEl.value;
      if (!client) {
        return;
      }
      client.scrollTop = offset;
      updateRange();
    };
    const scrollIntoView = index => {
      scrollToIndex(index);
    };
    const deleteItemSize = key => {
      delete sizesMap[key];
    };
    const recordSize = (index, el) => {
      const item = props.list[index];
      if (!item || !el) {
        return;
      }
      const key = item[props.itemKey];
      const size = props.horizontal ? el.offsetWidth : el.offsetHeight;
      if (size && size !== sizesMap[key]) {
        sizesMap[key] = size;
        /* 尺寸变了，前缀和要重建 */
        sizesVersion++;
        updateRange();
      }
    };
    const getItemPosByIndex = index => {
      return {
        start: getOffset(index),
        end: getOffset(index) + getItemSize(props.list[index])
      };
    };

    /*
     * start 原来只在 onMounted 里读一次。但很多场景是「组件先挂载、
     * 数据后到」——比如阅读器的目录面板，挂载时目录还在请求中，
     * start 算出来是 0，于是 3099 章的书打开目录永远停在第一章。
     *
     * 改成：数据到位的那一刻，如果指定了 start 且还没定位过，就定位一次。
     * 用 startApplied 保证只做一次 —— 后面用户自己滚、或者切换正倒序，
     * 都不会被强行拉回去。
     */
    let startApplied = false;
    /*
     * start 本身也可能是「后到」的：目录面板挂载时 readingBook.index 还是 0，
     * 等书的信息到位后 start 才变成真正的章节号。只监听 list.length 抓不到
     * 这种变化，所以再单独盯一下 start。
     */
    /*
     * 注意顺序：必须先 updateRange() 把内层撑到全量高度（minHeight），
     * 再设 scrollTop。否则内层高度还是 0，scrollTop 会被浏览器夹到 0，
     * 看起来就像「定位没生效」。
     */
    const applyStart = val => {
      nextTick(() => {
        const client = clientRefEl.value;
        /*
         * 容器还没显示出来（clientHeight 为 0）时不要标记「已定位」。
         * 典型场景：阅读器的目录面板挂在 el-popover 里，组件先挂载、
         * 面板此时是隐藏的 —— 这时候设 scrollTop 会被浏览器夹成 0，
         * 而一旦标记了 startApplied，就再也不会重试，用户永远停在第 1 章。
         *
         * 现在改成：没显示就什么都不做，等下一次 start / list 变化再试；
         * 真正显示了才标记。
         */
        if (!client || !client.clientHeight) {
          return;
        }
        startApplied = true;
        updateRange();
        nextTick(() => {
          scrollToIndex(val);
          /*
           * 再往上退一行。getOffset 用的是「估算尺寸」（sizesMap 还没填完时
           * 一律按 minSize 算），定位会略微超过目标，实测当前章会正好卡在
           * 可视区上沿上方 9px。退一行既保证它完整可见，也给它上面留一点上下文。
           */
          nextTick(() => {
            const el = clientRefEl.value;
            if (el) {
              el.scrollTop = Math.max(0, el.scrollTop - props.minSize);
            }
          });
        });
      });
    };
    watch(
      () => props.start,
      val => {
        if (val && props.list.length && !startApplied) {
          applyStart(val);
        }
      }
    );
    watch(
      () => props.list.length,
      () => {
        if (props.list.length <= 0) {
          reset();
          startApplied = false;
        } else if (props.start && !startApplied) {
          applyStart(props.start);
        } else {
          updateRange();
        }
      },
      { immediate: true }
    );

    /*
     * 这个组件头部注释写着「通过 ResizeObserver 观测每项实际高度，支持不定高列表」，
     * 但 recordSize（唯一会写 sizesMap 的函数）**全项目零调用点** ——
     * 只有定义和导出。于是 sizesMap 永远是空对象，getItemSize 对每一项
     * 都返回 props.minSize，listTotalSize 与实际高度脱节。
     *
     * 实测（书架 168 本，minSize 112）：
     *     listTotalSize() = 18816，而第 0 项实测 144px
     * 手动调一次 recordSize(0, el)：sizesMap 0 → 1，总量 18816 → 18848 ✓
     * 说明函数本身是好的，缺的只是调用。
     *
     * 注意：这是 setup() 里的闭包，**`this` 不是组件实例** ——
     * 之前写成 `this.$refs.items` 时 sizesMap 一直是 0。
     * 必须用 getCurrentInstance()。
     */
    const instance = getCurrentInstance();
    const measureRenderedItems = () => {
      /*
       * **关键**：getCurrentInstance() 返回的是内部实例，它的 `.refs`
       * 和公开代理上的 `$refs` **不是同一份**。
       *
       * 实测：函数跑了 6 次、instance 在，但 instance.refs.items 一直是 null，
       * 而同一时刻从外部读 virt.$refs 能看到 ["listRefEl","clientRefEl","items"]。
       * 所以必须走 instance.proxy.$refs。
       */
      const refs = instance && instance.proxy ? instance.proxy.$refs : null;
      const r = refs ? refs.items : null;
      const els = Array.isArray(r) ? r : r ? [r] : [];
      if (!els.length) {
        return;
      }
      const begin = reactiveData.renderBegin;
      els.forEach((el, i) => {
        recordSize(begin + i, el);
      });
    };
    onUpdated(measureRenderedItems);

    onMounted(() => {
      /* onUpdated 要等「之后」有更新才跑；挂载后不再变化的列表一次都不会触发它。 */
      nextTick(measureRenderedItems);
      const client = clientRefEl.value;
      if (client) {
        client.addEventListener("scroll", updateRange);
      }
      if (typeof ResizeObserver !== "undefined") {
        /*
         * 容器从隐藏变为可见（高度 0 → 300）时，补一次 start 定位。
         * 目录面板挂在 el-popover 里，挂载时是隐藏的，applyStart 会主动跳过；
         * 等用户点开面板，这里就是唯一能知道「现在能滚了」的时点。
         */
        resizeObserver = new ResizeObserver(() => {
          updateRange();
          if (props.start && !startApplied && clientRefEl.value && clientRefEl.value.clientHeight) {
            applyStart(props.start);
          }
        });
        if (client) {
          resizeObserver.observe(client);
        }
        if (listRefEl.value) {
          resizeObserver.observe(listRefEl.value);
        }
      }
      if (props.start) {
        scrollToIndex(props.start);
      } else if (props.offset) {
        scrollToOffset(props.offset);
      } else {
        updateRange();
      }
    });
    onBeforeUnmount(() => {
      const client = clientRefEl.value;
      if (client) {
        client.removeEventListener("scroll", updateRange);
      }
      if (resizeObserver) {
        resizeObserver.disconnect();
        resizeObserver = null;
      }
    });

    return {
      props,
      renderList,
      clientRefEl,
      listRefEl,
      reactiveData,
      sizesMap,
      resizeObserver,
      getOffset,
      listTotalSize,
      reset,
      scrollToIndex,
      manualRender,
      scrollIntoView,
      scrollToTop,
      scrollToBottom,
      scrollToOffset,
      getItemSize,
      deleteItemSize,
      forceUpdate,
      recordSize,
      getItemPosByIndex
    };
  },
  render() {
    const { renderList, reactiveData } = this;
    const {
      itemGap,
      itemKey,
      horizontal,
      listStyle,
      listClass,
      itemStyle,
      itemClass
    } = this.props;
    const slotFn = this.$scopedSlots.default;
    const h = this.$createElement;
    const items = renderList.map((item, i) => {
      const index = reactiveData.renderBegin + i;
      const style =
        typeof itemStyle === "function" ? itemStyle(item, index) : itemStyle;
      return h(
        "div",
        {
          key: item[itemKey],
          ref: "items",
          refInFor: true,
          class: [itemClass, "virt-list__item"],
          style: [style, itemGap ? `padding: ${itemGap / 2}px 0;` : ""],
          attrs: { "data-index": index }
        },
        slotFn ? slotFn({ itemData: item, index }) : []
      );
    });
    const sizeProp = horizontal ? "minWidth" : "minHeight";
    const padProp = horizontal ? "paddingLeft" : "paddingTop";
    const totalSize = this.listTotalSize();
    return h(
      "div",
      {
        ref: "clientRefEl",
        class: "virt-list__client",
        style: "width: 100%; height: 100%; overflow: auto;"
      },
      [
        h(
          "div",
          {
            ref: "listRefEl",
            class: ["virt-list__inner", listClass],
            style: [
              listStyle,
              {
               /*
                 * minHeight 和 paddingTop 原来是**相加**的：
                 * 实测 457 章的目录，滚到底时
                 *     minHeight   = 13710  (457 × minSize 30)
                 *     paddingTop  = 13380
                 *     inner 高度  = 27090  ← 正好两者之和
                 * 于是列表底部多出 13483px 的空白，滚动条比例也是错的。
                 *
                 * 试过把 minHeight 改成 `totalSize - virtualSize` ——
                 * 会让列表直接塌成 0 项，不可用，已还原。
                 *
                 * 正确做法是让 padding 算进高度里面：border-box。
                 * minHeight 仍是整表高度，paddingTop 只是在其中留出位置。
                 */
                boxSizing: "border-box",
                [sizeProp]: totalSize + "px",
                [padProp]: reactiveData.virtualSize + "px"
              }
            ]
          },
          items
        )
      ]
    );
  }
});

export default VirtList
