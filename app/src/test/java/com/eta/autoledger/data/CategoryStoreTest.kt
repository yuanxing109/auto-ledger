package com.eta.autoledger.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test

class CategoryStoreTest {

    @Before
    fun resetCategoryStore() {
        CategoryStore.resetForTest()
    }

    @After
    fun clearCategoryStore() {
        CategoryStore.resetForTest()
    }

    @Test
    fun `持久化树保留自定义项并允许清空默认子分类`() {
        val tree = CategoryStore.decodeSubCategoryTree(
            """{"expense":{"餐饮":["外卖","夜宵","夜宵"],"教育":[]}}""",
        )

        assertEquals(listOf("外卖", "夜宵"), tree[0]?.get("餐饮"))
        assertEquals(emptyList<String>(), tree[0]?.get("教育"))
        assertTrue((tree[0]?.get("交通") ?: emptyList()).isNotEmpty())
        assertTrue((tree[1]?.get("转账") ?: emptyList()).isNotEmpty())
    }

    @Test
    fun `损坏的持久化树回退到默认分类`() {
        val tree = CategoryStore.decodeSubCategoryTree("not-json")

        assertEquals(CategoryStore.decodeSubCategoryTree(null), tree)
        assertTrue((tree[0]?.get("餐饮") ?: emptyList()).contains("奶茶咖啡"))
    }

    @Test
    fun `子分类名称会去除多余空白并拒绝空值`() {
        assertEquals("工作餐", CategoryStore.normalizeSubCategoryName("  工作餐  "))
        assertEquals("工作 餐", CategoryStore.normalizeSubCategoryName("工作   餐"))
        assertNull(CategoryStore.normalizeSubCategoryName("   "))
        assertTrue("餐饮" in CategoryStore.primaryCategories)
    }

    @Test
    fun `内置子分类与用户自定义子分类可以区分`() {
        val tree = CategoryStore.decodeSubCategoryTree(
            """{"expense":{"餐饮":["外卖","夜宵"]}}""",
        )

        val builtIn = CategoryStore.defaultSubCategories("餐饮")
        val custom = tree[0]?.get("餐饮").orEmpty().filterNot(builtIn::contains)
        assertEquals(listOf("夜宵"), custom)
    }

    @Test
    fun `保存手打的新子分类后自动联想源会包含它`() {
        CategoryStore.rememberForTest(
            type = 0,
            category = "餐饮",
            names = CategoryStore.subCategories(0, "餐饮") + "夜宵",
        )

        assertTrue("夜宵" in CategoryStore.subCategories(0, "餐饮"))
        assertTrue(CategoryStore.customSubCategories(0, "餐饮").contains("夜宵"))
    }

    @Test
    fun `自定义主分类追加在系统分类之后并保留来源`() {
        CategoryStore.rememberCustomPrimaryForTest(0, listOf("工作"))

        assertTrue(CategoryStore.isSystemPrimary(0, "餐饮"))
        assertFalse(CategoryStore.isSystemPrimary(0, "工作"))
        assertEquals(CategoryStore.expense + "工作", CategoryStore.manualNames(0))
    }

    @Test
    fun `系统默认子分类与用户子分类来源可区分`() {
        CategoryStore.rememberForTest(
            type = 0,
            category = "餐饮",
            names = CategoryStore.subCategories(0, "餐饮") + "夜宵",
        )

        assertTrue(CategoryStore.isSystemSubCategory(0, "餐饮", "外卖"))
        assertFalse(CategoryStore.isSystemSubCategory(0, "餐饮", "夜宵"))
    }

    @Test
    fun `自定义主分类下的子分类全部属于用户分类`() {
        CategoryStore.rememberCustomPrimaryForTest(0, listOf("工作"))
        CategoryStore.rememberForTest(0, "工作", listOf("项目A"))

        assertTrue("工作" in CategoryStore.manualNames(0))
        assertTrue(CategoryStore.isCustomSubCategory(0, "工作", "项目A"))
    }

    @Test
    fun `自定义主分类持久化会过滤系统分类和重复项`() {
        val decoded = CategoryStore.decodeCustomPrimaryCategories(
            """{"expense":["餐饮","工作","工作"," "],"income":["副业"]}""",
        )

        assertEquals(listOf("工作"), decoded[0])
        assertEquals(listOf("副业"), decoded[1])
    }

    @Test
    fun `默认子分类拥有独立图标`() {
        assertEquals("🛵", CategoryStore.subCategoryEmoji("外卖"))
        assertEquals("🚕", CategoryStore.subCategoryEmoji("打车租车"))
        assertEquals("🍚", CategoryStore.subCategoryEmoji("早中晚餐"))
        assertFalse(
            CategoryStore.subCategoryEmoji("外卖") ==
                CategoryStore.subCategoryEmoji("打车租车"),
        )
    }

    @Test
    fun `用户子分类图标按名称稳定生成`() {
        val first = CategoryStore.subCategoryEmoji("项目A")
        val second = CategoryStore.subCategoryEmoji("项目A")

        assertEquals(first, second)
        assertTrue(first.isNotBlank())
    }
}
